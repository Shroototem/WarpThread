package shroototem.warpthread.layer1;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.Clamp;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class VfsService implements AutoCloseable {
	private static final int DEFAULT_MAX_OPEN_CHANNELS = 256;
	private static final ListingCache.Listing EMPTY_LISTING = new ListingCache.Listing(true, List.of(), List.of());
	private static final long MAX_BUFFERED_STORED_BYTES = 1024L * 1024L;
	private static final long MAX_BUFFERED_DEFLATED_BYTES = 2L * 1024L * 1024L;

	private final VfsIndex index;
	private final HotAssetBlob hotAssetBlob;
	private final ArchiveChannelPool channelPool;
	private final LayerState layerState;
	private final ListingCache listings = new ListingCache(this::buildListing);
	private final Set<Integer> invalidatedArchives = ConcurrentHashMap.newKeySet();

	private final LongAdder vfsLookupHits = new LongAdder();
	private final LongAdder vfsLookupMisses = new LongAdder();
	private final LongAdder vfsListCalls = new LongAdder();
	private final LongAdder hotAssetHits = new LongAdder();
	private final LongAdder namespaceCacheHits = new LongAdder();

	private VfsService(VfsIndex index, HotAssetBlob hotAssetBlob, LayerState layerState) {
		this.index = index;
		this.hotAssetBlob = hotAssetBlob;
		this.channelPool = new ArchiveChannelPool(DEFAULT_MAX_OPEN_CHANNELS);
		this.layerState = layerState;
	}

	public static VfsService openFromCache(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		LayerState layerState,
		Logger logger
	) throws IOException {
		MappedCacheFile indexFile = cacheManager.openMapped(ArenaCacheManager.VFS_INDEX_FILE);
		VfsIndex index;
		try {
			index = VfsIndex.open(indexFile, expectedFingerprint);
		} catch (IOException | RuntimeException e) {
			cacheManager.closeMapping(ArenaCacheManager.VFS_INDEX_FILE);
			throw e;
		}

		HotAssetBlob hotBlob = null;
		Path hotPath = cacheManager.resolve(ArenaCacheManager.HOT_ASSETS_FILE);
		if (Files.isRegularFile(hotPath)) {
			try {
				MappedCacheFile hotFile = cacheManager.openMapped(ArenaCacheManager.HOT_ASSETS_FILE);
				hotBlob = HotAssetBlob.open(hotFile, expectedFingerprint);
			} catch (IOException | HotAssetBlob.UncheckedValidationException e) {
				cacheManager.closeMapping(ArenaCacheManager.HOT_ASSETS_FILE);
				logger.warn("[WarpThread] Hot asset blob unavailable; continuing with direct VFS offsets: {}",
					e.getMessage());
				hotBlob = null;
			}
		}

		return new VfsService(index, hotBlob, layerState);
	}

	public VfsIndex index() {
		return this.index;
	}

	public boolean isArchiveActive(int archiveId) {
		return this.layerState.isEnabled(LayerId.LAYER_1_VFS)
			&& archiveId >= 0
			&& archiveId < this.index.archiveCount()
			&& !this.invalidatedArchives.contains(archiveId);
	}

	public Integer resolveArchiveId(Path archivePath) {
		if (!this.layerState.isEnabled(LayerId.LAYER_1_VFS) || archivePath == null) {
			return null;
		}
		Integer id = this.index.findArchiveId(archivePath);
		if (id == null || this.invalidatedArchives.contains(id)) {
			return null;
		}
		return id;
	}

	public void refreshArchiveStates() {
		int count = this.index.archiveCount();
		for (int id = 0; id < count; id++) {
			if (this.invalidatedArchives.contains(id)) {
				continue;
			}
			VfsArchiveRecord rec = this.index.getArchive(id);
			try {
				if (!Files.isRegularFile(rec.archivePath())) {
					invalidateArchive(id, rec.archivePath());
					continue;
				}
				BasicFileAttributes attrs = Files.readAttributes(rec.archivePath(), BasicFileAttributes.class);
				if (attrs.size() != rec.fileSize() || attrs.lastModifiedTime().toMillis() != rec.lastModifiedMillis()) {
					invalidateArchive(id, rec.archivePath());
				}
			} catch (IOException ignored) {
				invalidateArchive(id, rec.archivePath());
			}
		}
	}

	private void invalidateArchive(int archiveId, Path archivePath) {
		this.invalidatedArchives.add(archiveId);
		this.channelPool.invalidate(archivePath);
	}

	public Set<String> getNamespaces(int archiveId, String packPrefix, PackType packType) {
		if (!isArchiveActive(archiveId)) {
			return null;
		}
		String prefixDir = buildPackPrefixDir(packPrefix, packType);
		if (this.index.isNamespaceCacheHit(archiveId, prefixDir)) {
			this.namespaceCacheHits.increment();
		}
		Set<String> raw = this.index.getNamespaces(archiveId, prefixDir);
		if (raw.isEmpty()) {
			return Set.of();
		}
		Set<String> valid = null;
		for (String ns : raw) {
			if (Ids.isNamespace(ns)) {
				if (valid == null) {
					valid = new HashSet<>(raw.size());
				}
				valid.add(ns);
			}
		}
		return valid == null ? Set.of() : Collections.unmodifiableSet(valid);
	}

	/** Finds the resource pack namespaces of all archives, which the first resource reload asks for one by one. */
	public void prepareNamespaces() {
		String prefixDir = buildPackPrefixDir("", PackType.CLIENT_RESOURCES);
		for (int archive = 0; archive < this.index.archiveCount(); archive++) {
			if (isArchiveActive(archive)) {
				this.index.getNamespaces(archive, prefixDir);
			}
		}
	}

	/**
	 * Returns:
	 *   - {@code null} when Layer 1 cannot serve this archive or entry (caller must fall back to vanilla).
	 *   - {@code Optional.empty()} when the archive IS indexed and active, and the resource does not exist.
	 *   - {@code Optional.of(supplier)} when the resource exists and can be opened via VFS.
	 */
	public Optional<IoSupplier<InputStream>> getResource(int archiveId, String rawEntryPath) {
		if (!isArchiveActive(archiveId)) {
			return null;
		}
		String normalized = PathNormalization.normalizeZipEntryPath(rawEntryPath);
		VfsEntry entry = this.index.getEntry(archiveId, normalized);
		if (entry == null) {
			this.vfsLookupMisses.increment();
			return Optional.empty();
		}
		if (!entry.isDirectReadable()) {
			return null;
		}
		this.vfsLookupHits.increment();
		return Optional.of(() -> openStream(entry));
	}

	/**
	 * Returns {@code true} if the listing was satisfied via VFS, or {@code false} to fall back to vanilla.
	 */
	public boolean listResources(
		int archiveId,
		String packPrefix,
		PackType packType,
		String namespace,
		String path,
		boolean strictVanillaTrailingSlash,
		PackResources.ResourceOutput output
	) {
		if (!isArchiveActive(archiveId)) {
			return false;
		}
		String nsPrefix = buildPackPrefixDir(packPrefix, packType) + namespace + "/";
		String searchPrefix;
		if (strictVanillaTrailingSlash) {
			searchPrefix = nsPrefix + path + "/";
		} else {
			String trimmed = trimSlashes(PathNormalization.normalizeZipEntryPath(path));
			searchPrefix = trimmed.isEmpty() ? nsPrefix : nsPrefix + trimmed + "/";
		}

		return list(archiveId, namespace, nsPrefix, searchPrefix, output);
	}

	/**
	 * Lists resources using a direct pack-type directory prefix (e.g. {@code "assets/"} or {@code "data/"}).
	 * Returns {@code true} if satisfied via VFS, or {@code false} to fall back to vanilla.
	 */
	public boolean listResourcesAtPrefix(
		int archiveId,
		String packTypeDirPrefix,
		String namespace,
		String path,
		PackResources.ResourceOutput output
	) {
		if (!isArchiveActive(archiveId)) {
			return false;
		}
		String normalizedBase = PathNormalization.normalizePrefix(packTypeDirPrefix);
		String nsPrefix = normalizedBase + namespace + "/";
		String trimmed = trimSlashes(PathNormalization.normalizeZipEntryPath(path));
		String searchPrefix = trimmed.isEmpty() ? nsPrefix : nsPrefix + trimmed + "/";

		return list(archiveId, namespace, nsPrefix, searchPrefix, output);
	}

	private boolean list(int archiveId, String namespace, String nsPrefix, String searchPrefix, PackResources.ResourceOutput output) {
		ListingCache.Listing listing = this.listings.get(new ListingCache.Question(archiveId, namespace, nsPrefix, searchPrefix));
		if (!listing.readable()) {
			return false;
		}
		this.vfsListCalls.increment();
		List<Identifier> ids = listing.ids();
		for (int i = 0; i < ids.size(); i++) {
			output.accept(ids.get(i), listing.suppliers().get(i));
		}
		return true;
	}

	private ListingCache.Listing buildListing(ListingCache.Question question) {
		List<VfsEntry> entries = this.index.listByPrefix(question.archiveId(), question.searchPrefix());
		// Every entry has to be directly readable, or the game has to do the whole listing itself.
		for (VfsEntry entry : entries) {
			if (!entry.isDirectReadable()) {
				return new ListingCache.Listing(false, List.of(), List.of());
			}
		}
		if (entries.isEmpty()) {
			return EMPTY_LISTING;
		}
		int nsPrefixLen = question.namespacePrefix().length();
		List<Identifier> ids = new ArrayList<>(entries.size());
		List<IoSupplier<InputStream>> suppliers = new ArrayList<>(entries.size());
		for (VfsEntry entry : entries) {
			Identifier id = Identifier.tryBuild(question.namespace(), entry.path().substring(nsPrefixLen));
			if (id != null) {
				ids.add(id);
				suppliers.add(() -> openStream(entry));
			}
		}
		return new ListingCache.Listing(true, ids, suppliers);
	}

	/** Builds the large listings of an earlier start in the background. */
	public void prepareListings(Path file) {
		this.listings.prepare(ListingCache.read(file), Clamp.of(Runtime.getRuntime().availableProcessors() / 4, 1, 4));
	}

	/** Frees the listings and remembers which ones were needed. */
	public void finishListings(Path file) throws IOException {
		List<String> questions = this.listings.stop();
		if (!questions.isEmpty() && !Set.copyOf(questions).equals(Set.copyOf(ListingCache.read(file)))) {
			ListingCache.write(file, questions);
		}
	}

	public InputStream openStream(VfsEntry entry) throws IOException {
		if (entry.isHotCached() && this.hotAssetBlob != null && this.hotAssetBlob.isOpen()) {
			try {
				InputStream hotStream = this.hotAssetBlob.openStream(entry.hotBlobOffset(), entry.hotBlobLength());
				this.hotAssetHits.increment();
				return hotStream;
			} catch (IllegalStateException ignored) {
				// Hot blob was closed concurrently during invalidation/shutdown; fall through to channel read.
			}
		}

		VfsArchiveRecord archive = this.index.getArchive(entry.archiveId());
		if (entry.compressionMethod() == 0) {
			if (entry.compressedSize() <= MAX_BUFFERED_STORED_BYTES) {
				byte[] data = readExactBytes(archive.archivePath(), entry.dataOffset(), (int) entry.compressedSize());
				return new ByteArrayInputStream(data);
			}
			ArchiveChannelPool.Lease lease = this.channelPool.acquire(archive.archivePath());
			return new BoundedChannelInputStream(lease, entry.dataOffset(), entry.compressedSize(), false);
		}
		if (entry.compressionMethod() == 8) {
			if (entry.compressedSize() <= MAX_BUFFERED_DEFLATED_BYTES) {
				int compLen = (int) entry.compressedSize();
				// Extra trailing 0 dummy byte required by Inflater(true) nowrap mode.
				byte[] compBuf = new byte[compLen + 1];
				readIntoBuffer(archive.archivePath(), entry.dataOffset(), compBuf, compLen);
				return new OwnedInflaterInputStream(new ByteArrayInputStream(compBuf), new Inflater(true));
			}
			ArchiveChannelPool.Lease lease = this.channelPool.acquire(archive.archivePath());
			BoundedChannelInputStream rawStream =
				new BoundedChannelInputStream(lease, entry.dataOffset(), entry.compressedSize(), true);
			return new OwnedInflaterInputStream(rawStream, new Inflater(true));
		}
		throw new IOException("Unsupported ZIP compression method: " + entry.compressionMethod());
	}

	public String formatStats() {
		return "Layer 1 VFS Stats      : archives=" + this.index.archiveCount()
			+ ", entries=" + this.index.entryCount()
			+ ", hits=" + this.vfsLookupHits.sum()
			+ ", misses=" + this.vfsLookupMisses.sum()
			+ ", listCalls=" + this.vfsListCalls.sum()
			+ ", hotHits=" + this.hotAssetHits.sum()
			+ ", nsCacheHits=" + this.namespaceCacheHits.sum()
			+ ", invalidated=" + this.invalidatedArchives.size();
	}

	public long hotAssetHits() {
		return this.hotAssetHits.sum();
	}

	public long lookupHits() {
		return this.vfsLookupHits.sum();
	}

	public long lookupMisses() {
		return this.vfsLookupMisses.sum();
	}

	public long listCalls() {
		return this.vfsListCalls.sum();
	}

	public long namespaceCacheHits() {
		return this.namespaceCacheHits.sum();
	}

	private byte[] readExactBytes(Path archivePath, long offset, int length) throws IOException {
		byte[] buf = new byte[length];
		readIntoBuffer(archivePath, offset, buf, length);
		return buf;
	}

	private void readIntoBuffer(Path archivePath, long offset, byte[] target, int length) throws IOException {
		if (length == 0) {
			return;
		}
		try (ArchiveChannelPool.Lease lease = this.channelPool.acquire(archivePath)) {
			ByteBuffer bb = ByteBuffer.wrap(target, 0, length);
			ZipArchiveScanner.readFullyAt(lease.channel(), bb, offset);
		}
	}

	private static String buildPackPrefixDir(String packPrefix, PackType packType) {
		String dir = packType.getDirectory() + "/";
		if (packPrefix == null || packPrefix.isEmpty()) {
			return dir;
		}
		return PathNormalization.normalizePrefix(packPrefix) + dir;
	}

	private static String trimSlashes(String value) {
		int start = 0;
		int end = value.length();
		while (start < end && value.charAt(start) == '/') {
			start++;
		}
		while (end > start && value.charAt(end - 1) == '/') {
			end--;
		}
		return value.substring(start, end);
	}

	@Override
	public void close() {
		this.channelPool.close();
		if (this.hotAssetBlob != null) {
			this.hotAssetBlob.close();
		}
		this.index.close();
	}

	private static final class BoundedChannelInputStream extends InputStream {
		private final ArchiveChannelPool.Lease lease;
		private long position;
		private long remaining;
		private boolean appendDummyZero;
		private final AtomicBoolean closed = new AtomicBoolean(false);
		private final byte[] singleByte = new byte[1];

		BoundedChannelInputStream(
			ArchiveChannelPool.Lease lease,
			long startOffset,
			long length,
			boolean appendDummyZero
		) {
			this.lease = lease;
			this.position = startOffset;
			this.remaining = length;
			this.appendDummyZero = appendDummyZero;
		}

		@Override
		public int read() throws IOException {
			int n = read(this.singleByte, 0, 1);
			return n < 0 ? -1 : (this.singleByte[0] & 0xFF);
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			if (this.closed.get()) {
				throw new IOException("Stream closed");
			}
			if (len == 0) {
				return 0;
			}
			if (this.remaining <= 0L) {
				if (this.appendDummyZero) {
					this.appendDummyZero = false;
					b[off] = 0;
					return 1;
				}
				return -1;
			}
			int toRead = (int) Math.min(len, this.remaining);
			ByteBuffer bb = ByteBuffer.wrap(b, off, toRead);
			int read = this.lease.channel().read(bb, this.position);
			if (read < 0) {
				this.remaining = 0L;
				if (this.appendDummyZero) {
					this.appendDummyZero = false;
					b[off] = 0;
					return 1;
				}
				return -1;
			}
			this.position += read;
			this.remaining -= read;
			return read;
		}

		@Override
		public void close() {
			if (this.closed.compareAndSet(false, true)) {
				this.lease.close();
			}
		}
	}

	private static final class OwnedInflaterInputStream extends InflaterInputStream {
		private final AtomicBoolean ended = new AtomicBoolean(false);

		OwnedInflaterInputStream(InputStream in, Inflater inflater) {
			super(in, inflater, 8192);
		}

		@Override
		public void close() throws IOException {
			try {
				super.close();
			} finally {
				if (this.ended.compareAndSet(false, true)) {
					this.inf.end();
				}
			}
		}
	}
}
