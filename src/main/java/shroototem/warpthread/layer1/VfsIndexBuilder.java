package shroototem.warpthread.layer1;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class VfsIndexBuilder {
	public record BuildResult(int archiveCount, int entryCount, int hotAssetCount, long hotAssetBytes) {
	}

	private VfsIndexBuilder() {
	}

	public static BuildResult build(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		Path modsDir,
		Path resourcePacksDir,
		Logger logger
	) throws IOException {
		return build(cacheManager, fingerprint, modsDir, resourcePacksDir, List.of(), logger);
	}

	public static BuildResult build(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		Path modsDir,
		Path resourcePacksDir,
		Collection<Path> extraArchives,
		Logger logger
	) throws IOException {
		List<ArchiveTarget> targets = discoverArchives(modsDir, resourcePacksDir, extraArchives);
		List<ScannedArchive> scannedArchives = scanInParallel(targets, logger);

		// Build hot assets blob and VFS index records.
		CRC32 hotCrc = new CRC32();
		long[] hotBytesWritten = {0L};
		int[] hotAssetCount = {0};

		List<EntryRecordData> allEntries = new ArrayList<>();
		List<ArchiveRecordData> archiveRecords = new ArrayList<>(scannedArchives.size());
		ByteArrayOutputStream stringPool = new ByteArrayOutputStream(Math.max(4096, scannedArchives.size() * 256));

		int totalEntryCount = 0;
		for (ScannedArchive scanned : scannedArchives) {
			totalEntryCount += scanned.entries().size();
		}
		int[] archiveStartEntryIdx = new int[scannedArchives.size()];
		int[] hotOffsets = new int[totalEntryCount];
		java.util.Arrays.fill(hotOffsets, -1);
		int[] hotLengths = new int[totalEntryCount];

		// Collect archive records, string pool, and entry metadata in deterministic order.
		int runningIdx = 0;
		for (int archiveId = 0; archiveId < scannedArchives.size(); archiveId++) {
			ScannedArchive scanned = scannedArchives.get(archiveId);
			archiveStartEntryIdx[archiveId] = runningIdx;
			byte[] keyBytes = scanned.target().canonicalKey().getBytes(StandardCharsets.UTF_8);
			int keyOffset = stringPool.size();
			stringPool.write(keyBytes, 0, keyBytes.length);
			archiveRecords.add(new ArchiveRecordData(
				keyOffset,
				keyBytes.length,
				scanned.target().fileSize(),
				scanned.target().lastModifiedMillis()
			));
			for (ZipArchiveScanner.ScannedEntry entry : scanned.entries()) {
				byte[] pathBytes = entry.normalizedPath().getBytes(StandardCharsets.UTF_8);
				int pathOffset = stringPool.size();
				stringPool.write(pathBytes, 0, pathBytes.length);
				int storedMethod = entry.supported() ? entry.compressionMethod() : -1;
				allEntries.add(new EntryRecordData(
					archiveId,
					pathOffset,
					pathBytes.length,
					storedMethod,
					entry.dataOffset(),
					entry.compressedSize(),
					entry.uncompressedSize(),
					-1,
					0
				));
				runningIdx++;
			}
		}

		cacheManager.writeCacheFileAtomically(ArenaCacheManager.HOT_ASSETS_FILE, hotChannel -> {
			// Reserve 40-byte header; fill at the end after CRC32 is known.
			hotChannel.position(BinaryHeader.SIZE);
			long hotOffset = 0L;
			ByteBuffer hotWriteBuf = ByteBuffer.allocate(256 * 1024);
			Inflater reusableInflater = new Inflater(true);

			try {
				// Pass 1: client-priority assets (pack.mcmeta, assets/**) first so server data/ never crowds them out.
				// Pass 2: remaining hot JSON/mcmeta (data/** etc.) if capacity remains.
				for (int pass = 0; pass < 2 && hotOffset < HotAssetBlob.MAX_HOT_BLOB_BYTES; pass++) {
					boolean clientPriorityPass = (pass == 0);
					for (int archiveId = 0; archiveId < scannedArchives.size() && hotOffset < HotAssetBlob.MAX_HOT_BLOB_BYTES; archiveId++) {
						ScannedArchive scanned = scannedArchives.get(archiveId);
						int baseIdx = archiveStartEntryIdx[archiveId];
						try (FileChannel archiveChannel = openArchiveForHotPack(scanned, clientPriorityPass)) {
							if (archiveChannel == null) {
								continue;
							}
							List<ZipArchiveScanner.ScannedEntry> entries = scanned.entries();
							for (int i = 0; i < entries.size(); i++) {
								if (hotOffset >= HotAssetBlob.MAX_HOT_BLOB_BYTES) {
									break;
								}
								ZipArchiveScanner.ScannedEntry entry = entries.get(i);
								if (!isHotCandidateForPass(entry, clientPriorityPass)) {
									continue;
								}
								if (hotOffset + entry.uncompressedSize() > HotAssetBlob.MAX_HOT_BLOB_BYTES) {
									continue;
								}
								byte[] inflated = tryExtractHotBytes(archiveChannel, entry, reusableInflater);
								if (inflated != null && inflated.length == (int) entry.uncompressedSize()) {
									int entryIdx = baseIdx + i;
									hotOffsets[entryIdx] = (int) hotOffset;
									hotLengths[entryIdx] = inflated.length;
									writeBuffered(hotChannel, hotWriteBuf, inflated);
									hotCrc.update(inflated, 0, inflated.length);
									hotOffset += inflated.length;
									hotAssetCount[0]++;
								}
							}
						}
					}
				}
				flushBuffer(hotChannel, hotWriteBuf);
			} finally {
				reusableInflater.end();
			}

			hotBytesWritten[0] = hotOffset;
			BinaryHeader hotHeader = new BinaryHeader(
				BinaryHeader.HOT_ASSETS_MAGIC,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				fingerprint.high(),
				fingerprint.low(),
				hotOffset,
				(int) hotCrc.getValue(),
				0
			);
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			hotHeader.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFullyAt(hotChannel, headerBuf, 0L);
		});

		for (int i = 0; i < allEntries.size(); i++) {
			if (hotOffsets[i] >= 0) {
				EntryRecordData e = allEntries.get(i);
				allEntries.set(i, new EntryRecordData(
					e.archiveId(),
					e.pathOffset(),
					e.pathLen(),
					e.compressionMethod(),
					e.dataOffset(),
					e.compressedSize(),
					e.uncompressedSize(),
					hotOffsets[i],
					hotLengths[i]
				));
			}
		}

		byte[] poolBytes = stringPool.toByteArray();
		int archiveCount = archiveRecords.size();
		int entryCount = allEntries.size();
		int stringPoolRelOffset = VfsIndex.PAYLOAD_HEADER_SIZE
			+ archiveCount * VfsIndex.ARCHIVE_RECORD_SIZE
			+ entryCount * VfsIndex.ENTRY_RECORD_SIZE;
		long payloadSize = (long) stringPoolRelOffset + poolBytes.length;

		cacheManager.writeCacheFileAtomically(ArenaCacheManager.VFS_INDEX_FILE, indexChannel -> {
			indexChannel.position(BinaryHeader.SIZE);
			CRC32 indexCrc = new CRC32();

			ByteBuffer payloadHeader = ByteBuffer.allocate(VfsIndex.PAYLOAD_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN);
			payloadHeader.putInt(archiveCount);
			payloadHeader.putInt(entryCount);
			payloadHeader.putInt(stringPoolRelOffset);
			payloadHeader.putInt(poolBytes.length);
			payloadHeader.flip();
			writeAndHash(indexChannel, payloadHeader, indexCrc);

			ByteBuffer archiveBuf = ByteBuffer.allocate(Math.max(VfsIndex.ARCHIVE_RECORD_SIZE, 4096))
				.order(ByteOrder.LITTLE_ENDIAN);
			for (ArchiveRecordData rec : archiveRecords) {
				if (archiveBuf.remaining() < VfsIndex.ARCHIVE_RECORD_SIZE) {
					archiveBuf.flip();
					writeAndHash(indexChannel, archiveBuf, indexCrc);
					archiveBuf.clear();
				}
				archiveBuf.putInt(rec.pathOffset());
				archiveBuf.putInt(rec.pathLen());
				archiveBuf.putLong(rec.fileSize());
				archiveBuf.putLong(rec.lastModifiedMillis());
			}
			if (archiveBuf.position() > 0) {
				archiveBuf.flip();
				writeAndHash(indexChannel, archiveBuf, indexCrc);
			}

			ByteBuffer entryBuf = ByteBuffer.allocate(Math.max(VfsIndex.ENTRY_RECORD_SIZE, 16 * 1024))
				.order(ByteOrder.LITTLE_ENDIAN);
			for (EntryRecordData entry : allEntries) {
				if (entryBuf.remaining() < VfsIndex.ENTRY_RECORD_SIZE) {
					entryBuf.flip();
					writeAndHash(indexChannel, entryBuf, indexCrc);
					entryBuf.clear();
				}
				entryBuf.putInt(entry.archiveId());
				entryBuf.putInt(entry.pathOffset());
				entryBuf.putInt(entry.pathLen());
				entryBuf.putInt(entry.compressionMethod());
				entryBuf.putLong(entry.dataOffset());
				entryBuf.putLong(entry.compressedSize());
				entryBuf.putLong(entry.uncompressedSize());
				entryBuf.putInt(entry.hotBlobOffset());
				entryBuf.putInt(entry.hotBlobLength());
			}
			if (entryBuf.position() > 0) {
				entryBuf.flip();
				writeAndHash(indexChannel, entryBuf, indexCrc);
			}

			if (poolBytes.length > 0) {
				indexCrc.update(poolBytes, 0, poolBytes.length);
				AtomicFileIO.writeFully(indexChannel, ByteBuffer.wrap(poolBytes));
			}

			BinaryHeader vfsHeader = new BinaryHeader(
				BinaryHeader.VFS_MAGIC,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				fingerprint.high(),
				fingerprint.low(),
				payloadSize,
				(int) indexCrc.getValue(),
				0
			);
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			vfsHeader.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFullyAt(indexChannel, headerBuf, 0L);
		});

		return new BuildResult(archiveCount, entryCount, hotAssetCount[0], hotBytesWritten[0]);
	}

	private static void writeAndHash(FileChannel channel, ByteBuffer buffer, CRC32 crc) throws IOException {
		byte[] arr = buffer.array();
		int offset = buffer.arrayOffset() + buffer.position();
		int len = buffer.remaining();
		crc.update(arr, offset, len);
		AtomicFileIO.writeFully(channel, buffer);
	}

	private static boolean isHotCandidateForPass(ZipArchiveScanner.ScannedEntry entry, boolean clientPriorityPass) {
		return HotAssetBlob.isHotCandidate(entry.normalizedPath(), entry.uncompressedSize(), entry.supported())
			&& HotAssetBlob.isClientPriorityHotPath(entry.normalizedPath()) == clientPriorityPass;
	}

	private static FileChannel openArchiveForHotPack(ScannedArchive scanned, boolean clientPriorityPass) {
		boolean anyHot = false;
		for (ZipArchiveScanner.ScannedEntry entry : scanned.entries()) {
			if (isHotCandidateForPass(entry, clientPriorityPass)) {
				anyHot = true;
				break;
			}
		}
		if (!anyHot) {
			return null;
		}
		try {
			return FileChannel.open(scanned.target().path(), StandardOpenOption.READ);
		} catch (IOException ignored) {
			return null;
		}
	}

	private static void writeBuffered(FileChannel channel, ByteBuffer buf, byte[] data) throws IOException {
		if (data.length > buf.remaining()) {
			flushBuffer(channel, buf);
		}
		if (data.length >= buf.capacity()) {
			AtomicFileIO.writeFully(channel, ByteBuffer.wrap(data));
		} else {
			buf.put(data);
		}
	}

	private static void flushBuffer(FileChannel channel, ByteBuffer buf) throws IOException {
		if (buf.position() > 0) {
			buf.flip();
			AtomicFileIO.writeFully(channel, buf);
			buf.clear();
		}
	}

	private static byte[] tryExtractHotBytes(FileChannel channel, ZipArchiveScanner.ScannedEntry entry, Inflater inflater) {
		int expectedLen = (int) entry.uncompressedSize();
		try {
			if (entry.compressionMethod() == 0) {
				if (entry.compressedSize() != entry.uncompressedSize()) {
					return null;
				}
				byte[] data = new byte[expectedLen];
				ZipArchiveScanner.readFullyAt(channel, ByteBuffer.wrap(data), entry.dataOffset());
				return data;
			}
			if (entry.compressionMethod() == 8) {
				if (entry.compressedSize() < 0L || entry.compressedSize() > 1024L * 1024L) {
					return null;
				}
				int compLen = (int) entry.compressedSize();
				// Extra trailing 0 dummy byte required by Inflater(true) nowrap mode.
				byte[] compBuf = new byte[compLen + 1];
				ZipArchiveScanner.readFullyAt(channel, ByteBuffer.wrap(compBuf, 0, compLen), entry.dataOffset());
				inflater.reset();
				try {
					inflater.setInput(compBuf, 0, compBuf.length);
					byte[] out = new byte[expectedLen];
					int total = 0;
					while (total < expectedLen && !inflater.finished()) {
						int n = inflater.inflate(out, total, expectedLen - total);
						if (n == 0) {
							if (inflater.needsInput() || inflater.needsDictionary()) {
								return null;
							}
						} else {
							total += n;
						}
					}
					return total == expectedLen ? out : null;
				} catch (DataFormatException ignored) {
					return null;
				}
			}
		} catch (IOException ignored) {
			return null;
		}
		return null;
	}

	private static List<ArchiveTarget> discoverArchives(
		Path modsDir,
		Path resourcePacksDir,
		Collection<Path> extraArchives
	) {
		Map<String, ArchiveTarget> byKey = new LinkedHashMap<>();
		collectArchivesFromDir(modsDir, 2, byKey);
		collectArchivesFromDir(resourcePacksDir, 1, byKey);
		if (extraArchives != null) {
			for (Path extra : extraArchives) {
				addSingleArchive(extra, byKey);
			}
		}
		List<ArchiveTarget> list = new ArrayList<>(byKey.values());
		list.sort(Comparator.comparing(ArchiveTarget::canonicalKey));
		return list;
	}

	private static void addSingleArchive(Path file, Map<String, ArchiveTarget> out) {
		// A mod inside of another mod's file cannot be read directly.
		if (file == null || file.getFileSystem() != FileSystems.getDefault() || !Files.isRegularFile(file)) {
			return;
		}
		Path namePath = file.getFileName();
		if (namePath == null) {
			return;
		}
		String name = namePath.toString().toLowerCase(Locale.ROOT);
		if (!name.endsWith(".jar") && !name.endsWith(".zip")) {
			return;
		}
		Path normalized = file.toAbsolutePath().normalize();
		String key = PathNormalization.canonicalArchiveKey(normalized);
		if (out.containsKey(key)) {
			return;
		}
		try {
			BasicFileAttributes attrs = Files.readAttributes(normalized, BasicFileAttributes.class);
			out.put(key, new ArchiveTarget(key, normalized, attrs.size(), attrs.lastModifiedTime().toMillis()));
		} catch (IOException ignored) {
			// Skip unreadable file.
		}
	}

	private static void collectArchivesFromDir(Path dir, int maxDepth, Map<String, ArchiveTarget> out) {
		if (dir == null || !Files.isDirectory(dir)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(dir, maxDepth)) {
			walk.filter(Files::isRegularFile).forEach(file -> {
				Path namePath = file.getFileName();
				if (namePath == null) {
					return;
				}
				String name = namePath.toString().toLowerCase(Locale.ROOT);
				if (name.startsWith(".") || (!name.endsWith(".jar") && !name.endsWith(".zip"))) {
					return;
				}
				Path normalized = file.toAbsolutePath().normalize();
				String key = PathNormalization.canonicalArchiveKey(normalized);
				if (out.containsKey(key)) {
					return;
				}
				try {
					BasicFileAttributes attrs = Files.readAttributes(normalized, BasicFileAttributes.class);
					out.put(key, new ArchiveTarget(key, normalized, attrs.size(), attrs.lastModifiedTime().toMillis()));
				} catch (IOException ignored) {
					// Skip unreadable file.
				}
			});
		} catch (IOException ignored) {
			// Skip unreadable directory.
		}
	}

	private static List<ScannedArchive> scanInParallel(List<ArchiveTarget> targets, Logger logger) {
		if (targets.isEmpty()) {
			return List.of();
		}
		int threads = Math.min(8, Math.max(1, Runtime.getRuntime().availableProcessors() - 2));
		if (threads == 1 || targets.size() < 4) {
			List<ScannedArchive> results = new ArrayList<>(targets.size());
			for (ArchiveTarget target : targets) {
				ScannedArchive scanned = scanOne(target, logger);
				if (scanned != null) {
					results.add(scanned);
				}
			}
			return results;
		}

		AtomicInteger threadId = new AtomicInteger(1);
		ExecutorService executor = Executors.newFixedThreadPool(threads, runnable -> {
			Thread t = new Thread(runnable, "WarpThread-VfsScan-" + threadId.getAndIncrement());
			t.setDaemon(true);
			return t;
		});
		try {
			List<Future<ScannedArchive>> futures = new ArrayList<>(targets.size());
			for (ArchiveTarget target : targets) {
				Callable<ScannedArchive> task = () -> scanOne(target, logger);
				futures.add(executor.submit(task));
			}
			List<ScannedArchive> results = new ArrayList<>(targets.size());
			for (Future<ScannedArchive> future : futures) {
				try {
					ScannedArchive scanned = future.get();
					if (scanned != null) {
						results.add(scanned);
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				} catch (ExecutionException e) {
					logger.warn("[WarpThread] Unexpected error scanning archive: {}", e.getMessage());
				}
			}
			return results;
		} finally {
			executor.shutdownNow();
		}
	}

	private static ScannedArchive scanOne(ArchiveTarget target, Logger logger) {
		try {
			List<ZipArchiveScanner.ScannedEntry> entries = ZipArchiveScanner.scanArchive(target.path());
			return new ScannedArchive(target, entries);
		} catch (IOException e) {
			logger.warn("[WarpThread] Skipping malformed/unreadable archive {} during VFS indexing: {}",
				target.path(), e.getMessage());
			return null;
		}
	}

	private record ArchiveTarget(String canonicalKey, Path path, long fileSize, long lastModifiedMillis) {
	}

	private record ScannedArchive(ArchiveTarget target, List<ZipArchiveScanner.ScannedEntry> entries) {
	}

	private record ArchiveRecordData(int pathOffset, int pathLen, long fileSize, long lastModifiedMillis) {
	}

	private record EntryRecordData(
		int archiveId,
		int pathOffset,
		int pathLen,
		int compressionMethod,
		long dataOffset,
		long compressedSize,
		long uncompressedSize,
		int hotBlobOffset,
		int hotBlobLength
	) {
	}
}
