package shroototem.warpthread.layer0;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;

public record BinaryHeader(
	int magic,
	int schemaVersion,
	long fingerprintHigh,
	long fingerprintLow,
	long payloadSize,
	int payloadCrc32,
	int flags
) {
	public static final int SIZE = 40;
	public static final int CURRENT_SCHEMA_VERSION = 1;
	public static final int VFS_MAGIC = 0x57545646;            // "WTVF"
	public static final int HOT_ASSETS_MAGIC = 0x57544841;     // "WTHA"
	public static final int ATLAS_MAGIC = 0x57544154;          // "WTAT"
	public static final int CLASS_ORDER_MAGIC = 0x5754434F;    // "WTCO"
	public static final int MODEL_CACHE_MAGIC = 0x57544D44;    // "WTMD"
	public static final int BYTECODE_CACHE_MAGIC = 0x57544243; // "WTBC"
	public static final int UNIHEX_MAGIC = 0x57545548;         // "WTUH"
	public static final int SPRITE_BANK_MAGIC = 0x57545342;    // "WTSB"

	private static final int CRC_CHUNK_SIZE = 64 * 1024;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	public void writeTo(ByteBuffer buffer) {
		buffer.order(ByteOrder.LITTLE_ENDIAN);
		buffer.putInt(this.magic);
		buffer.putInt(this.schemaVersion);
		buffer.putLong(this.fingerprintHigh);
		buffer.putLong(this.fingerprintLow);
		buffer.putLong(this.payloadSize);
		buffer.putInt(this.payloadCrc32);
		buffer.putInt(this.flags);
	}

	public static BinaryHeader readFrom(MemorySegment segment) throws IOException {
		if (segment.byteSize() < SIZE) {
			throw new IOException("Cache file smaller than BinaryHeader size (" + segment.byteSize() + " < " + SIZE + ")");
		}
		return new BinaryHeader(
			segment.get(INT_LE, 0L),
			segment.get(INT_LE, 4L),
			segment.get(LONG_LE, 8L),
			segment.get(LONG_LE, 16L),
			segment.get(LONG_LE, 24L),
			segment.get(INT_LE, 32L),
			segment.get(INT_LE, 36L)
		);
	}

	public void validate(
		int expectedMagic,
		int expectedSchemaVersion,
		ModpackFingerprint expectedFingerprint,
		long actualFileSize,
		MemorySegment segment
	) throws IOException {
		if (this.magic != expectedMagic) {
			throw new IOException(String.format(
				"Cache magic mismatch: expected 0x%08x, got 0x%08x", expectedMagic, this.magic
			));
		}
		if (this.schemaVersion != expectedSchemaVersion) {
			throw new IOException("Cache schema version mismatch: expected " + expectedSchemaVersion + ", got " + this.schemaVersion);
		}
		if (this.fingerprintHigh != expectedFingerprint.high() || this.fingerprintLow != expectedFingerprint.low()) {
			throw new IOException("Cache fingerprint mismatch: expected " + expectedFingerprint.toHex());
		}
		if (this.payloadSize < 0L || actualFileSize != SIZE + this.payloadSize) {
			throw new IOException("Cache payload size mismatch: header=" + this.payloadSize + ", fileSize=" + actualFileSize);
		}
		int computedCrc = computeCrc32(segment.asSlice(SIZE, this.payloadSize));
		if (computedCrc != this.payloadCrc32) {
			throw new IOException(String.format(
				"Cache CRC32 mismatch: expected 0x%08x, computed 0x%08x", this.payloadCrc32, computedCrc
			));
		}
	}

	public static int computeCrc32(MemorySegment slice) {
		CRC32 crc = new CRC32();
		long remaining = slice.byteSize();
		long offset = 0L;
		byte[] buffer = new byte[(int) Math.min(remaining, CRC_CHUNK_SIZE)];
		while (remaining > 0L) {
			int toCopy = (int) Math.min(remaining, buffer.length);
			MemorySegment.copy(slice, ValueLayout.JAVA_BYTE, offset, buffer, 0, toCopy);
			crc.update(buffer, 0, toCopy);
			offset += toCopy;
			remaining -= toCopy;
		}
		return (int) crc.getValue();
	}

	public static int computeCrc32(byte[] data, int offset, int length) {
		CRC32 crc = new CRC32();
		crc.update(data, offset, length);
		return (int) crc.getValue();
	}
}
