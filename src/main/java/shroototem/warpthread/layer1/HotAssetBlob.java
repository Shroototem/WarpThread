package shroototem.warpthread.layer1;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class HotAssetBlob implements AutoCloseable {
	public static final int MAX_HOT_ENTRY_SIZE = 32 * 1024;
	public static final long MAX_HOT_BLOB_BYTES = 128L * 1024L * 1024L;

	private final MappedCacheFile mappedFile;
	private final long payloadSize;

	private HotAssetBlob(MappedCacheFile mappedFile, long payloadSize) {
		this.mappedFile = mappedFile;
		this.payloadSize = payloadSize;
	}

	public static boolean isHotCandidate(String normalizedPath, long uncompressedSize, boolean supported) {
		if (!supported || uncompressedSize <= 0L || uncompressedSize > MAX_HOT_ENTRY_SIZE) {
			return false;
		}
		String lower = normalizedPath.toLowerCase(Locale.ROOT);
		return lower.endsWith(".json") || lower.endsWith(".mcmeta");
	}

	public static boolean isClientPriorityHotPath(String normalizedPath) {
		String lower = normalizedPath.toLowerCase(Locale.ROOT);
		return lower.equals("pack.mcmeta") || lower.startsWith("assets/") || lower.contains("/assets/");
	}

	public static HotAssetBlob open(MappedCacheFile mappedFile, ModpackFingerprint expectedFingerprint) throws IOException {
		long fileSize = mappedFile.byteSize();
		BinaryHeader header = mappedFile.withSegment(segment -> {
			try {
				BinaryHeader h = BinaryHeader.readFrom(segment);
				h.validate(
					BinaryHeader.HOT_ASSETS_MAGIC,
					BinaryHeader.CURRENT_SCHEMA_VERSION,
					expectedFingerprint,
					fileSize,
					segment
				);
				return h;
			} catch (IOException e) {
				throw new UncheckedValidationException(e);
			}
		});
		return new HotAssetBlob(mappedFile, header.payloadSize());
	}

	public boolean isOpen() {
		return this.mappedFile.isOpen();
	}

	public long payloadSize() {
		return this.payloadSize;
	}

	public byte[] readEntryBytes(int hotBlobOffset, int hotBlobLength) {
		if (hotBlobOffset < 0 || hotBlobLength < 0 || (long) hotBlobOffset + hotBlobLength > this.payloadSize) {
			throw new IndexOutOfBoundsException(
				"Hot asset range out of bounds: offset=" + hotBlobOffset + ", length=" + hotBlobLength
					+ ", payloadSize=" + this.payloadSize
			);
		}
		return this.mappedFile.copyBytes(BinaryHeader.SIZE + (long) hotBlobOffset, hotBlobLength);
	}

	public InputStream openStream(int hotBlobOffset, int hotBlobLength) {
		return new ByteArrayInputStream(readEntryBytes(hotBlobOffset, hotBlobLength));
	}

	@Override
	public void close() {
		this.mappedFile.close();
	}

	static final class UncheckedValidationException extends RuntimeException {
		private final IOException cause;

		UncheckedValidationException(IOException cause) {
			super(cause);
			this.cause = cause;
		}

		IOException ioCause() {
			return this.cause;
		}
	}
}
