package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shroototem.warpthread.layer3.ClassOrderCache;

class ArenaCacheManagerTest {
	private static final ModpackFingerprint FP = new ModpackFingerprint(0x1122334455667788L, 0x99AABBCCDDEEFF00L);

	@TempDir
	Path tempDir;

	@Test
	void mapReadCloseOverwriteAndDeleteHaveNoLingeringLocks() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		byte[] payload1 = "WarpThread Arena Segment v1".getBytes(StandardCharsets.UTF_8);
		byte[] payload2 = "WarpThread Replaced Atomically v2!".getBytes(StandardCharsets.UTF_8);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			manager.writeBytesAtomically("sample.bin", payload1);

			MappedCacheFile mapped = manager.openMapped("sample.bin");
			assertTrue(mapped.isOpen());
			assertArrayEquals(payload1, mapped.copyBytes(0L, payload1.length));

			// Writing atomically must close the active arena first, then replace cleanly.
			manager.writeBytesAtomically("sample.bin", payload2);
			assertFalse(mapped.isOpen());
			assertThrows(IllegalStateException.class, () -> mapped.copyBytes(0L, 4));

			MappedCacheFile remapped = manager.openMapped("sample.bin");
			assertArrayEquals(payload2, remapped.copyBytes(0L, payload2.length));

			// Explicit unmap + delete immediately succeeds with zero lingering locks.
			manager.closeMapping("sample.bin");
			assertFalse(remapped.isOpen());
			assertDoesNotThrow(() -> Files.delete(manager.resolve("sample.bin")));
			assertFalse(Files.exists(manager.resolve("sample.bin")));
		}
	}

	@Test
	void modChangeKeepsOnlyWhatNeedNotMatch() throws IOException {
		try (ArenaCacheManager manager = new ArenaCacheManager(this.tempDir.resolve("cache"))) {
			ClassOrderCache.write(manager, FP, List.of("some.mod.Thing"));
			manager.writeBytesAtomically(ArenaCacheManager.MOD_TIMES_FILE, "a=1".getBytes(StandardCharsets.UTF_8));
			manager.writeBytesAtomically(ArenaCacheManager.VFS_INDEX_FILE, new byte[8]);
			manager.writeBytesAtomically(ArenaCacheManager.LISTINGS_FILE, new byte[8]);
			manager.writeBytesAtomically("atlas_x.bin", new byte[8]);

			manager.invalidateAfterModChange();

			assertEquals(Optional.of(List.of("some.mod.Thing")), ClassOrderCache.read(manager));
			assertTrue(Files.exists(manager.resolve(ArenaCacheManager.MOD_TIMES_FILE)));
			assertFalse(Files.exists(manager.resolve(ArenaCacheManager.VFS_INDEX_FILE)));
			assertFalse(Files.exists(manager.resolve(ArenaCacheManager.LISTINGS_FILE)));
			assertFalse(Files.exists(manager.resolve("atlas_x.bin")));
		}
	}

	@Test
	void concurrentReadsAndDeterministicCloseSucceed() throws Exception {
		Path cacheDir = this.tempDir.resolve("cache");
		byte[] data = new byte[64 * 1024];
		for (int i = 0; i < data.length; i++) {
			data[i] = (byte) (i * 31 + 7);
		}

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			manager.writeBytesAtomically("concurrent.bin", data);
			MappedCacheFile mapped = manager.openMapped("concurrent.bin");

			int threads = 8;
			ExecutorService pool = Executors.newFixedThreadPool(threads);
			CountDownLatch start = new CountDownLatch(1);
			List<Future<Boolean>> futures = new ArrayList<>();
			for (int t = 0; t < threads; t++) {
				int threadIdx = t;
				futures.add(pool.submit(() -> {
					start.await();
					for (int iter = 0; iter < 100; iter++) {
						int off = (threadIdx * 1024 + iter * 16) % (data.length - 128);
						byte[] slice = mapped.copyBytes(off, 128);
						for (int i = 0; i < 128; i++) {
							if (slice[i] != data[off + i]) {
								return false;
							}
						}
					}
					return true;
				}));
			}
			start.countDown();
			for (Future<Boolean> f : futures) {
				assertTrue(f.get(10, TimeUnit.SECONDS));
			}
			pool.shutdown();
			assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

			assertTrue(manager.deleteCacheFile("concurrent.bin"));
			assertFalse(mapped.isOpen());
			assertFalse(Files.exists(manager.resolve("concurrent.bin")));
		}
	}

	@Test
	void binaryHeaderValidationRejectsTamperedMetadataAndPayload() throws IOException {
		byte[] payload = "deterministic-payload-data".getBytes(StandardCharsets.UTF_8);
		int crc = BinaryHeader.computeCrc32(payload, 0, payload.length);
		BinaryHeader header = new BinaryHeader(
			BinaryHeader.VFS_MAGIC,
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			FP.high(),
			FP.low(),
			payload.length,
			crc,
			0
		);

		byte[] validBytes = buildFileBytes(header, payload);
		Path file = this.tempDir.resolve("header.bin");
		Files.write(file, validBytes);

		try (MappedCacheFile mapped = MappedCacheFile.openReadOnly(file)) {
			mapped.withSegment(seg -> {
				assertDoesNotThrow(() -> {
					BinaryHeader read = BinaryHeader.readFrom(seg);
					assertEquals(header, read);
					read.validate(BinaryHeader.VFS_MAGIC, BinaryHeader.CURRENT_SCHEMA_VERSION, FP, mapped.byteSize(), seg);
				});
				BinaryHeader read = assertDoesNotThrow(() -> BinaryHeader.readFrom(seg));
				assertThrows(IOException.class, () -> read.validate(
					BinaryHeader.HOT_ASSETS_MAGIC, BinaryHeader.CURRENT_SCHEMA_VERSION, FP, mapped.byteSize(), seg
				));
				assertThrows(IOException.class, () -> read.validate(
					BinaryHeader.VFS_MAGIC, BinaryHeader.CURRENT_SCHEMA_VERSION + 1, FP, mapped.byteSize(), seg
				));
				assertThrows(IOException.class, () -> read.validate(
					BinaryHeader.VFS_MAGIC, BinaryHeader.CURRENT_SCHEMA_VERSION, new ModpackFingerprint(0L, 1L), mapped.byteSize(), seg
				));
				return null;
			});
		}

		// Flip a single bit in the payload and verify CRC32 rejection.
		byte[] corrupted = validBytes.clone();
		corrupted[BinaryHeader.SIZE + 3] ^= 0x01;
		Files.write(file, corrupted);
		try (MappedCacheFile mapped = MappedCacheFile.openReadOnly(file)) {
			mapped.withSegment(seg -> {
				assertThrows(IOException.class, () -> {
					BinaryHeader read = BinaryHeader.readFrom(seg);
					read.validate(BinaryHeader.VFS_MAGIC, BinaryHeader.CURRENT_SCHEMA_VERSION, FP, mapped.byteSize(), seg);
				});
				return null;
			});
		}
	}

	private static byte[] buildFileBytes(BinaryHeader header, byte[] payload) {
		ByteBuffer buf = ByteBuffer.allocate(BinaryHeader.SIZE + payload.length).order(ByteOrder.LITTLE_ENDIAN);
		header.writeTo(buf);
		buf.put(payload);
		return buf.array();
	}
}
