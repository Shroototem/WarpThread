package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Test;

class Lz4BlockCodecTest {
	@Test
	void roundTripsEmptyTinyRepetitiveAndRandomPayloads() throws IOException {
		assertRoundTrip(new byte[0]);
		assertRoundTrip(new byte[]{42});
		assertRoundTrip("hello".getBytes(StandardCharsets.UTF_8));
		assertRoundTrip("WarpThreadLZ4".getBytes(StandardCharsets.UTF_8));

		// Highly repetitive RGBA-like run (exercises overlapping RLE match copy).
		byte[] rle = new byte[128 * 1024];
		for (int i = 0; i < rle.length; i += 4) {
			rle[i] = 0x10;
			rle[i + 1] = 0x20;
			rle[i + 2] = (byte) 0xFF;
			rle[i + 3] = (byte) 0xFF;
		}
		byte[] compRle = Lz4BlockCodec.compress(rle);
		assertTrue(compRle.length < rle.length / 20, "Expected strong compression on repetitive RGBA data");
		assertArrayEquals(rle, Lz4BlockCodec.decompress(compRle, rle.length));

		// Random incompressible 256 KiB payload.
		byte[] random = new byte[256 * 1024];
		new Random(123456L).nextBytes(random);
		assertRoundTrip(random);

		// Single-byte RLE (offset == 1) and small overlapping periods (offset == 2..7).
		for (int period = 1; period <= 7; period++) {
			byte[] periodic = new byte[16 * 1024 + period];
			for (int i = 0; i < periodic.length; i++) {
				periodic[i] = (byte) (0x30 + (i % period));
			}
			assertRoundTrip(periodic);
		}

		// Repeated calls on the same thread exercise hash-table reuse without stale hits.
		Random rng = new Random(99L);
		for (int i = 0; i < 64; i++) {
			byte[] slice = new byte[64 + i * 37];
			rng.nextBytes(slice);
			for (int j = 0; j < slice.length / 2; j++) {
				slice[j] = (byte) (i & 0xFF);
			}
			assertRoundTrip(slice);
		}
	}

	@Test
	void rejectsTruncatedAndCorruptedStreams() {
		byte[] payload = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaWarpThread".getBytes(StandardCharsets.UTF_8);
		byte[] compressed = Lz4BlockCodec.compress(payload);
		byte[] truncated = new byte[Math.max(1, compressed.length - 3)];
		System.arraycopy(compressed, 0, truncated, 0, truncated.length);

		assertThrows(IOException.class, () -> Lz4BlockCodec.decompress(truncated, payload.length));
		assertThrows(IOException.class, () -> Lz4BlockCodec.decompress(compressed, payload.length + 10));
		assertThrows(IOException.class, () -> Lz4BlockCodec.decompress(new byte[]{1, 2}, 0));
	}

	@Test
	void roundTripsRepeatingPatternsOfVariousOffsets() throws IOException {
		for (int period : new int[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 16, 17, 32, 64}) {
			for (int totalLen : new int[]{period, period + 4, 15, 16, 17, 31, 32, 33, 64, 128, 1024, 4097}) {
				byte[] src = new byte[totalLen];
				for (int i = 0; i < totalLen; i++) {
					src[i] = (byte) ((i % period) * 37 + 11);
				}
				assertRoundTrip(src);
			}
		}
	}

	private static void assertRoundTrip(byte[] data) throws IOException {
		byte[] compressed = Lz4BlockCodec.compress(data);
		byte[] decompressed = Lz4BlockCodec.decompress(compressed, data.length);
		assertArrayEquals(data, decompressed);
	}
}
