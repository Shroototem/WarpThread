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

	private static void assertRoundTrip(byte[] data) throws IOException {
		byte[] compressed = Lz4BlockCodec.compress(data);
		byte[] decompressed = Lz4BlockCodec.decompress(compressed, data.length);
		assertArrayEquals(data, decompressed);
	}
}
