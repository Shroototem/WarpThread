package shroototem.warpthread.layer1;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ZipArchiveScanner {
	public record ScannedEntry(
		String normalizedPath,
		long dataOffset,
		long compressedSize,
		long uncompressedSize,
		int compressionMethod,
		long crc32,
		boolean supported
	) {
	}

	private static final int SIG_EOCD = 0x06054b50;
	private static final int SIG_ZIP64_LOCATOR = 0x07064b50;
	private static final int SIG_ZIP64_EOCD = 0x06064b50;
	private static final int SIG_CD_ENTRY = 0x02014b50;
	private static final int SIG_LOCAL_HEADER = 0x04034b50;
	private static final int EXTRA_ID_ZIP64 = 0x0001;

	private static final int EOCD_MIN_SIZE = 22;
	private static final int EOCD_MAX_COMMENT = 65535;
	private static final int ZIP64_LOCATOR_SIZE = 20;
	private static final int ZIP64_EOCD_MIN_SIZE = 56;
	private static final int CD_HEADER_SIZE = 46;
	private static final int LOCAL_HEADER_SIZE = 30;
	private static final int MAX_CD_BYTES = 128 * 1024 * 1024;

	private static final int MASK_16 = 0xFFFF;
	private static final long MASK_32 = 0xFFFFFFFFL;

	private ZipArchiveScanner() {
	}

	public static List<ScannedEntry> scanArchive(Path archivePath) throws IOException {
		try (FileChannel channel = FileChannel.open(archivePath, StandardOpenOption.READ)) {
			long fileSize = channel.size();
			if (fileSize < EOCD_MIN_SIZE) {
				throw new IOException("Archive too small to contain ZIP EOCD: " + archivePath);
			}

			CentralDirectoryInfo cdInfo = locateCentralDirectory(channel, fileSize, archivePath);
			if (cdInfo.entryCount() == 0L || cdInfo.cdSize() == 0L) {
				return List.of();
			}
			if (cdInfo.cdSize() < 0L || cdInfo.cdSize() > MAX_CD_BYTES) {
				throw new IOException("Unsupported ZIP central directory size: " + cdInfo.cdSize());
			}
			if (cdInfo.cdOffset() < 0L || cdInfo.cdOffset() + cdInfo.cdSize() > fileSize) {
				throw new IOException("ZIP central directory extends beyond EOF in " + archivePath);
			}

			ByteBuffer cdBuf = ByteBuffer.allocate((int) cdInfo.cdSize()).order(ByteOrder.LITTLE_ENDIAN);
			readFullyAt(channel, cdBuf, cdInfo.cdOffset());
			cdBuf.flip();

			ByteBuffer lfhBuf = ByteBuffer.allocate(LOCAL_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN);
			Map<String, ScannedEntry> deduped = new LinkedHashMap<>((int) Math.min(cdInfo.entryCount(), 4096L));

			long entryIndex = 0L;
			while (cdBuf.remaining() >= CD_HEADER_SIZE && (cdInfo.entryCount() < 0L || entryIndex < cdInfo.entryCount())) {
				entryIndex++;
				int pos = cdBuf.position();
				int sig = cdBuf.getInt(pos);
				if (sig != SIG_CD_ENTRY) {
					throw new IOException(String.format("Invalid central directory signature 0x%08x in %s", sig, archivePath));
				}

				int gpFlag = cdBuf.getShort(pos + 8) & MASK_16;
				int method = cdBuf.getShort(pos + 10) & MASK_16;
				long crc32 = cdBuf.getInt(pos + 16) & MASK_32;
				long compressedSize = cdBuf.getInt(pos + 20) & MASK_32;
				long uncompressedSize = cdBuf.getInt(pos + 24) & MASK_32;
				int fileNameLen = cdBuf.getShort(pos + 28) & MASK_16;
				int extraLen = cdBuf.getShort(pos + 30) & MASK_16;
				int commentLen = cdBuf.getShort(pos + 32) & MASK_16;
				long localHeaderOffset = cdBuf.getInt(pos + 42) & MASK_32;

				int nextPos = pos + CD_HEADER_SIZE + fileNameLen + extraLen + commentLen;
				if (nextPos > cdBuf.limit()) {
					throw new IOException("Truncated central directory entry in " + archivePath);
				}

				byte[] nameBytes = new byte[fileNameLen];
				cdBuf.position(pos + CD_HEADER_SIZE);
				cdBuf.get(nameBytes, 0, fileNameLen);

				int extraStart = pos + CD_HEADER_SIZE + fileNameLen;
				if (uncompressedSize == MASK_32 || compressedSize == MASK_32 || localHeaderOffset == MASK_32) {
					Zip64Fields z64 = parseZip64Extra(cdBuf, extraStart, extraLen, uncompressedSize, compressedSize, localHeaderOffset);
					uncompressedSize = z64.uncompressedSize();
					compressedSize = z64.compressedSize();
					localHeaderOffset = z64.localHeaderOffset();
				}

				cdBuf.position(nextPos);

				// Decode entry name (UTF-8 when flag bit 11 is set; UTF-8 fallback otherwise).
				String rawName = new String(nameBytes, StandardCharsets.UTF_8);
				if (rawName.endsWith("/")) {
					continue;
				}
				String normalizedPath = PathNormalization.normalizeZipEntryPath(rawName);
				if (normalizedPath.isEmpty() || normalizedPath.endsWith("/")) {
					continue;
				}
				if (shouldSkipEntry(normalizedPath)) {
					continue;
				}

				// Always read the 30-byte Local File Header to get the real LFH extra field length.
				if (localHeaderOffset < 0L || localHeaderOffset + LOCAL_HEADER_SIZE > fileSize) {
					continue;
				}
				lfhBuf.clear();
				readFullyAt(channel, lfhBuf, localHeaderOffset);
				lfhBuf.flip();
				if (lfhBuf.getInt(0) != SIG_LOCAL_HEADER) {
					throw new IOException("Invalid local file header signature for " + normalizedPath + " in " + archivePath);
				}
				int lfhFileNameLen = lfhBuf.getShort(26) & MASK_16;
				int lfhExtraLen = lfhBuf.getShort(28) & MASK_16;
				long dataOffset = localHeaderOffset + LOCAL_HEADER_SIZE + lfhFileNameLen + lfhExtraLen;

				boolean encrypted = (gpFlag & 1) != 0;
				boolean supportedMethod = method == 0 || method == 8;
				boolean inBounds = compressedSize >= 0L && uncompressedSize >= 0L
					&& dataOffset >= 0L && dataOffset <= fileSize - compressedSize;
				boolean supported = !encrypted && supportedMethod && inBounds;

				deduped.put(normalizedPath, new ScannedEntry(
					normalizedPath,
					dataOffset,
					compressedSize,
					uncompressedSize,
					method,
					crc32,
					supported
				));
			}

			List<ScannedEntry> entries = new ArrayList<>(deduped.values());
			entries.sort(Comparator.comparing(ScannedEntry::normalizedPath));
			return entries;
		}
	}

	private static boolean shouldSkipEntry(String normalizedPath) {
		if (!normalizedPath.endsWith(".class")) {
			return false;
		}
		return !normalizedPath.startsWith("assets/") && !normalizedPath.startsWith("data/");
	}

	private static CentralDirectoryInfo locateCentralDirectory(FileChannel channel, long fileSize, Path archivePath)
		throws IOException {
		int searchSize = (int) Math.min(fileSize, EOCD_MIN_SIZE + EOCD_MAX_COMMENT);
		long searchStart = fileSize - searchSize;
		ByteBuffer tail = ByteBuffer.allocate(searchSize).order(ByteOrder.LITTLE_ENDIAN);
		readFullyAt(channel, tail, searchStart);
		tail.flip();

		int eocdRelativeOffset = -1;
		for (int i = searchSize - EOCD_MIN_SIZE; i >= 0; i--) {
			if (tail.getInt(i) == SIG_EOCD) {
				int commentLen = tail.getShort(i + 20) & MASK_16;
				if (i + EOCD_MIN_SIZE + commentLen == searchSize) {
					eocdRelativeOffset = i;
					break;
				}
			}
		}
		if (eocdRelativeOffset < 0) {
			throw new IOException("ZIP End of Central Directory not found in " + archivePath);
		}

		long eocdOffset = searchStart + eocdRelativeOffset;
		long entryCount = tail.getShort(eocdRelativeOffset + 10) & MASK_16;
		long cdSize = tail.getInt(eocdRelativeOffset + 12) & MASK_32;
		long cdOffset = tail.getInt(eocdRelativeOffset + 16) & MASK_32;

		boolean needsZip64 = entryCount == MASK_16 || cdSize == MASK_32 || cdOffset == MASK_32;
		if (needsZip64 && eocdOffset >= ZIP64_LOCATOR_SIZE) {
			ByteBuffer locator = ByteBuffer.allocate(ZIP64_LOCATOR_SIZE).order(ByteOrder.LITTLE_ENDIAN);
			readFullyAt(channel, locator, eocdOffset - ZIP64_LOCATOR_SIZE);
			locator.flip();
			if (locator.getInt(0) == SIG_ZIP64_LOCATOR) {
				long zip64EocdOffset = locator.getLong(8);
				if (zip64EocdOffset >= 0L && zip64EocdOffset + ZIP64_EOCD_MIN_SIZE <= fileSize) {
					ByteBuffer z64 = ByteBuffer.allocate(ZIP64_EOCD_MIN_SIZE).order(ByteOrder.LITTLE_ENDIAN);
					readFullyAt(channel, z64, zip64EocdOffset);
					z64.flip();
					if (z64.getInt(0) != SIG_ZIP64_EOCD) {
						throw new IOException("Invalid ZIP64 EOCD signature in " + archivePath);
					}
					entryCount = z64.getLong(32);
					cdSize = z64.getLong(40);
					cdOffset = z64.getLong(48);
				}
			}
		}

		return new CentralDirectoryInfo(entryCount, cdSize, cdOffset);
	}

	private static Zip64Fields parseZip64Extra(
		ByteBuffer cdBuf,
		int extraStart,
		int extraLen,
		long uncompressedSize,
		long compressedSize,
		long localHeaderOffset
	) {
		int cursor = extraStart;
		int limit = extraStart + extraLen;
		long uSize = uncompressedSize;
		long cSize = compressedSize;
		long lfhOffset = localHeaderOffset;

		while (cursor + 4 <= limit) {
			int headerId = cdBuf.getShort(cursor) & MASK_16;
			int dataSize = cdBuf.getShort(cursor + 2) & MASK_16;
			int fieldPos = cursor + 4;
			int fieldEnd = fieldPos + dataSize;
			if (fieldEnd > limit) {
				break;
			}
			if (headerId == EXTRA_ID_ZIP64) {
				int p = fieldPos;
				if (uSize == MASK_32 && p + 8 <= fieldEnd) {
					uSize = cdBuf.getLong(p);
					p += 8;
				}
				if (cSize == MASK_32 && p + 8 <= fieldEnd) {
					cSize = cdBuf.getLong(p);
					p += 8;
				}
				if (lfhOffset == MASK_32 && p + 8 <= fieldEnd) {
					lfhOffset = cdBuf.getLong(p);
				}
				break;
			}
			cursor = fieldEnd;
		}
		return new Zip64Fields(uSize, cSize, lfhOffset);
	}

	static void readFullyAt(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
		long pos = position;
		while (buffer.hasRemaining()) {
			int read = channel.read(buffer, pos);
			if (read < 0) {
				throw new IOException("Unexpected EOF while reading ZIP at offset " + pos);
			}
			pos += read;
		}
	}

	private record CentralDirectoryInfo(long entryCount, long cdSize, long cdOffset) {
	}

	private record Zip64Fields(long uncompressedSize, long compressedSize, long localHeaderOffset) {
	}
}
