package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.ModpackFingerprint;

class UnihexCacheCodecTest {
	@TempDir
	Path tempDir;

	@Test
	void roundTripsAllFourGlyphKindsRejectsMismatchesAndDeletesCleanly() throws IOException {
		Path cacheDir = this.tempDir.resolve("unihex-cache");
		ModpackFingerprint fp = new ModpackFingerprint(0x11223344L, 0x55667788L);
		String key = "minecraft:font/unifont.zip";
		long configHash = 0xABCDEF0123456789L;

		byte[] b8 = new byte[16];
		byte[] s16 = new byte[32];
		byte[] i24 = new byte[64];
		byte[] i32 = new byte[64];
		for (int i = 0; i < b8.length; i++) {
			b8[i] = (byte) (i * 3 + 1);
		}
		for (int i = 0; i < s16.length; i++) {
			s16[i] = (byte) (i * 5 + 2);
		}
		for (int i = 0; i < i24.length; i++) {
			i24[i] = (byte) (i * 7 + 3);
		}
		for (int i = 0; i < i32.length; i++) {
			i32[i] = (byte) (i * 11 + 4);
		}

		List<UnihexCacheCodec.CachedUnihexGlyph> glyphs = List.of(
			new UnihexCacheCodec.CachedUnihexGlyph(0x0041, UnihexCacheCodec.KIND_BYTE_8, (byte) 0, (byte) 7, b8),
			new UnihexCacheCodec.CachedUnihexGlyph(0x4E00, UnihexCacheCodec.KIND_SHORT_16, (byte) 0, (byte) 15, s16),
			new UnihexCacheCodec.CachedUnihexGlyph(0x1F600, UnihexCacheCodec.KIND_INT_24, (byte) 0, (byte) 23, i24),
			new UnihexCacheCodec.CachedUnihexGlyph(0x1F680, UnihexCacheCodec.KIND_INT_32, (byte) 1, (byte) 30, i32)
		);
		UnihexCacheCodec.CachedUnihexTable table = new UnihexCacheCodec.CachedUnihexTable(key, configHash, glyphs);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			UnihexCacheCodec.write(manager, fp, table);
			String fileName = UnihexCacheCodec.fileNameFor(key);
			assertTrue(Files.isRegularFile(manager.resolve(fileName)));

			Optional<UnihexCacheCodec.CachedUnihexTable> loaded =
				UnihexCacheCodec.read(manager, fp, key, configHash);
			assertTrue(loaded.isPresent());
			assertEquals(key, loaded.get().key());
			assertEquals(configHash, loaded.get().configHash());
			assertEquals(4, loaded.get().glyphs().size());

			assertArrayEquals(b8, loaded.get().glyphs().get(0).rawBytes());
			assertEquals(UnihexCacheCodec.KIND_BYTE_8, loaded.get().glyphs().get(0).kind());
			assertArrayEquals(s16, loaded.get().glyphs().get(1).rawBytes());
			assertEquals(UnihexCacheCodec.KIND_SHORT_16, loaded.get().glyphs().get(1).kind());
			assertArrayEquals(i24, loaded.get().glyphs().get(2).rawBytes());
			assertEquals(UnihexCacheCodec.KIND_INT_24, loaded.get().glyphs().get(2).kind());
			assertArrayEquals(i32, loaded.get().glyphs().get(3).rawBytes());
			assertEquals(UnihexCacheCodec.KIND_INT_32, loaded.get().glyphs().get(3).kind());

			assertTrue(UnihexCacheCodec.read(manager, fp, key, configHash ^ 1L).isEmpty());
			assertTrue(UnihexCacheCodec.read(manager, new ModpackFingerprint(9L, 9L), key, configHash).isEmpty());

			assertTrue(manager.deleteCacheFile(fileName));
			assertFalse(Files.exists(manager.resolve(fileName)));
		}
	}
}
