package shroototem.warpthread.layer1;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class VfsIndex implements AutoCloseable {
	static final int PAYLOAD_HEADER_SIZE = 16;
	static final int ARCHIVE_RECORD_SIZE = 24;
	static final int ENTRY_RECORD_SIZE = 48;

	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	private final MappedCacheFile mappedFile;
	private final long entryTableOffset;
	private final VfsArchiveRecord[] archives;
	private final Map<String, Integer> archiveByKey;
	private final String[] entryPaths;
	private final Map<String, Integer>[] entryLookupByArchive;
	private final ConcurrentHashMap<NamespaceCacheKey, Set<String>> namespaceCache = new ConcurrentHashMap<>();

	private VfsIndex(
		MappedCacheFile mappedFile,
		long entryTableOffset,
		VfsArchiveRecord[] archives,
		Map<String, Integer> archiveByKey,
		String[] entryPaths,
		Map<String, Integer>[] entryLookupByArchive
	) {
		this.mappedFile = mappedFile;
		this.entryTableOffset = entryTableOffset;
		this.archives = archives;
		this.archiveByKey = archiveByKey;
		this.entryPaths = entryPaths;
		this.entryLookupByArchive = entryLookupByArchive;
	}

	@SuppressWarnings("unchecked")
	public static VfsIndex open(MappedCacheFile mappedFile, ModpackFingerprint expectedFingerprint) throws IOException {
		try {
			return mappedFile.withSegment(segment -> {
				try {
					long fileSize = mappedFile.byteSize();
					BinaryHeader header = BinaryHeader.readFrom(segment);
					header.validate(
						BinaryHeader.VFS_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						fileSize,
						segment
					);
					if (header.payloadSize() < PAYLOAD_HEADER_SIZE) {
						throw new IOException("VFS payload smaller than header: " + header.payloadSize());
					}

					long payloadBase = BinaryHeader.SIZE;
					int archiveCount = segment.get(INT_LE, payloadBase);
					int entryCount = segment.get(INT_LE, payloadBase + 4L);
					int stringPoolRelOffset = segment.get(INT_LE, payloadBase + 8L);
					int stringPoolSize = segment.get(INT_LE, payloadBase + 12L);

					if (archiveCount < 0 || entryCount < 0 || stringPoolRelOffset < 0 || stringPoolSize < 0) {
						throw new IOException("Negative count/offset in VFS payload header");
					}

					long archiveTableOffset = payloadBase + PAYLOAD_HEADER_SIZE;
					long entryTableOffset = archiveTableOffset + (long) archiveCount * ARCHIVE_RECORD_SIZE;
					long expectedStringPoolOffset = PAYLOAD_HEADER_SIZE
						+ (long) archiveCount * ARCHIVE_RECORD_SIZE
						+ (long) entryCount * ENTRY_RECORD_SIZE;
					if (stringPoolRelOffset != expectedStringPoolOffset
						|| expectedStringPoolOffset + stringPoolSize != header.payloadSize()) {
						throw new IOException("Corrupt VFS table layout in cache file");
					}
					long stringPoolBase = payloadBase + stringPoolRelOffset;

					String[] paths = new String[entryCount];
					int[] archiveStarts = new int[archiveCount];
					int[] archiveEnds = new int[archiveCount];
					Arrays.fill(archiveStarts, -1);

					Map<String, Integer>[] perArchiveMaps = new Map[archiveCount];
					for (int i = 0; i < archiveCount; i++) {
						perArchiveMaps[i] = new HashMap<>();
					}

					int prevArchiveId = -1;
					String prevPath = null;
					for (int row = 0; row < entryCount; row++) {
						long rowOffset = entryTableOffset + (long) row * ENTRY_RECORD_SIZE;
						int archiveId = segment.get(INT_LE, rowOffset);
						int pathOff = segment.get(INT_LE, rowOffset + 4L);
						int pathLen = segment.get(INT_LE, rowOffset + 8L);
						if (archiveId < 0 || archiveId >= archiveCount) {
							throw new IOException("Out-of-range archiveId " + archiveId + " in VFS entry " + row);
						}
						if (archiveId < prevArchiveId) {
							throw new IOException("VFS entries are not sorted by archiveId");
						}
						String entryPath = readUtf8(segment, stringPoolBase, stringPoolSize, pathOff, pathLen);
						if (archiveId == prevArchiveId && prevPath != null && entryPath.compareTo(prevPath) < 0) {
							throw new IOException("VFS entries are not sorted by path within archiveId " + archiveId);
						}
						paths[row] = entryPath;
						perArchiveMaps[archiveId].put(entryPath, row);
						if (archiveStarts[archiveId] < 0) {
							archiveStarts[archiveId] = row;
						}
						archiveEnds[archiveId] = row + 1;
						prevArchiveId = archiveId;
						prevPath = entryPath;
					}

					VfsArchiveRecord[] archives = new VfsArchiveRecord[archiveCount];
					Map<String, Integer> archiveByKey = new HashMap<>(Math.max(16, archiveCount * 2));
					for (int id = 0; id < archiveCount; id++) {
						long recOffset = archiveTableOffset + (long) id * ARCHIVE_RECORD_SIZE;
						int keyOff = segment.get(INT_LE, recOffset);
						int keyLen = segment.get(INT_LE, recOffset + 4L);
						long size = segment.get(LONG_LE, recOffset + 8L);
						long lastModified = segment.get(LONG_LE, recOffset + 16L);
						String key = readUtf8(segment, stringPoolBase, stringPoolSize, keyOff, keyLen);
						int start = archiveStarts[id] < 0 ? 0 : archiveStarts[id];
						int end = archiveStarts[id] < 0 ? 0 : archiveEnds[id];
						archives[id] = new VfsArchiveRecord(id, key, Path.of(key), size, lastModified, start, end);
						archiveByKey.put(key, id);
					}

					return new VfsIndex(mappedFile, entryTableOffset, archives, archiveByKey, paths, perArchiveMaps);
				} catch (IOException e) {
					throw new UncheckedIOBridge(e);
				}
			});
		} catch (UncheckedIOBridge bridge) {
			throw bridge.ioCause();
		}
	}

	public int archiveCount() {
		return this.archives.length;
	}

	public int entryCount() {
		return this.entryPaths.length;
	}

	public VfsArchiveRecord getArchive(int archiveId) {
		return this.archives[archiveId];
	}

	public Integer findArchiveId(Path archivePath) {
		return this.archiveByKey.get(PathNormalization.canonicalArchiveKey(archivePath));
	}

	public VfsEntry getEntry(int archiveId, String normalizedPath) {
		if (archiveId < 0 || archiveId >= this.archives.length) {
			return null;
		}
		Integer row = this.entryLookupByArchive[archiveId].get(normalizedPath);
		if (row == null) {
			return null;
		}
		return readEntryAtRow(row);
	}

	public List<VfsEntry> listByPrefix(int archiveId, String searchPrefix) {
		if (archiveId < 0 || archiveId >= this.archives.length) {
			return List.of();
		}
		VfsArchiveRecord archive = this.archives[archiveId];
		int start = archive.entryStartIndex();
		int end = archive.entryEndIndex();
		if (start >= end) {
			return List.of();
		}

		int first = firstIndexAtOrAfter(start, end, searchPrefix);
		if (first >= end || !this.entryPaths[first].startsWith(searchPrefix)) {
			return List.of();
		}

		int last = first;
		while (last < end && this.entryPaths[last].startsWith(searchPrefix)) {
			last++;
		}
		int count = last - first;
		int finalFirst = first;
		return this.mappedFile.withSegment(segment -> {
			List<VfsEntry> results = new ArrayList<>(count);
			for (int row = finalFirst; row < finalFirst + count; row++) {
				results.add(decodeEntry(segment, row));
			}
			return results;
		});
	}

	public Set<String> getNamespaces(int archiveId, String packPrefixDir) {
		NamespaceCacheKey key = new NamespaceCacheKey(archiveId, packPrefixDir);
		Set<String> cached = this.namespaceCache.get(key);
		if (cached != null) {
			return cached;
		}
		Set<String> computed = computeNamespaces(archiveId, packPrefixDir);
		Set<String> existing = this.namespaceCache.putIfAbsent(key, computed);
		return existing != null ? existing : computed;
	}

	public boolean isNamespaceCacheHit(int archiveId, String packPrefixDir) {
		return this.namespaceCache.containsKey(new NamespaceCacheKey(archiveId, packPrefixDir));
	}

	private Set<String> computeNamespaces(int archiveId, String packPrefixDir) {
		if (archiveId < 0 || archiveId >= this.archives.length) {
			return Set.of();
		}
		VfsArchiveRecord archive = this.archives[archiveId];
		int start = archive.entryStartIndex();
		int end = archive.entryEndIndex();
		if (start >= end) {
			return Set.of();
		}
		int idx = firstIndexAtOrAfter(start, end, packPrefixDir);
		int prefixLen = packPrefixDir.length();
		Set<String> namespaces = new HashSet<>();
		while (idx < end) {
			String entryPath = this.entryPaths[idx];
			if (!entryPath.startsWith(packPrefixDir)) {
				break;
			}
			int slash = entryPath.indexOf('/', prefixLen);
			if (slash > prefixLen) {
				String ns = entryPath.substring(prefixLen, slash);
				namespaces.add(ns);
			}
			idx++;
		}
		return namespaces.isEmpty() ? Set.of() : Collections.unmodifiableSet(namespaces);
	}

	private int firstIndexAtOrAfter(int start, int end, String target) {
		int idx = Arrays.binarySearch(this.entryPaths, start, end, target);
		return idx >= 0 ? idx : -(idx + 1);
	}

	private VfsEntry readEntryAtRow(int row) {
		return this.mappedFile.withSegment(segment -> decodeEntry(segment, row));
	}

	private VfsEntry decodeEntry(MemorySegment segment, int row) {
		long rowOffset = this.entryTableOffset + (long) row * ENTRY_RECORD_SIZE;
		int archiveId = segment.get(INT_LE, rowOffset);
		int method = segment.get(INT_LE, rowOffset + 12L);
		long dataOffset = segment.get(LONG_LE, rowOffset + 16L);
		long compressedSize = segment.get(LONG_LE, rowOffset + 24L);
		long uncompressedSize = segment.get(LONG_LE, rowOffset + 32L);
		int hotBlobOffset = segment.get(INT_LE, rowOffset + 40L);
		int hotBlobLength = segment.get(INT_LE, rowOffset + 44L);
		return new VfsEntry(
			archiveId,
			this.entryPaths[row],
			dataOffset,
			compressedSize,
			uncompressedSize,
			method,
			hotBlobOffset,
			hotBlobLength
		);
	}

	private static String readUtf8(MemorySegment segment, long poolBase, int poolSize, int offset, int length)
		throws IOException {
		if (offset < 0 || length < 0 || offset > poolSize - length) {
			throw new IOException("VFS string pool out of bounds: offset=" + offset + ", length=" + length);
		}
		if (length == 0) {
			return "";
		}
		byte[] bytes = new byte[length];
		MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, poolBase + offset, bytes, 0, length);
		return new String(bytes, StandardCharsets.UTF_8);
	}

	@Override
	public void close() {
		this.mappedFile.close();
	}

	private record NamespaceCacheKey(int archiveId, String packPrefixDir) {
	}

	private static final class UncheckedIOBridge extends RuntimeException {
		private final IOException cause;

		UncheckedIOBridge(IOException cause) {
			super(cause);
			this.cause = cause;
		}

		IOException ioCause() {
			return this.cause;
		}
	}
}
