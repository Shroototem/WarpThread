package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.ModpackFingerprint;

final class Layer2PreloaderTest {
	@TempDir
	Path tempDir;

	@Test
	void preloadsAtlasBankAndUnihexConcurrentlyValidatesMetadataAndUnmapsCleanly() throws IOException {
		ModpackFingerprint fp = new ModpackFingerprint(0x0102030405060708L, 0x1112131415161718L);
		long packHash = 0xDEADBEEFCAFEBABEL;
		long configHash = 0x123456789ABCDEF0L;
		String atlasLoc = "minecraft:textures/atlas/items.png";
		String bankLoc = "minecraft:textures/atlas/blocks.png";
		String unihexKey = "minecraft:font/unifont_pua.zip";

		byte[] pixel = new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
		byte[] glyphBytes = new byte[16];
		for (int i = 0; i < glyphBytes.length; i++) {
			glyphBytes[i] = (byte) (i * 7);
		}

		try (ArenaCacheManager manager = new ArenaCacheManager(this.tempDir)) {
			AtlasCacheCodec.write(
				manager,
				fp,
				new AtlasCacheData.CachedAtlasData(
					atlasLoc, 16, 16, 0, 0, 1024, packHash,
					List.of(new AtlasCacheData.CachedSpriteData(
						"minecraft:item/apple", 0, 0, 0, 2, 2, 2, 2,
						false, false, 0, 0.0f, null, new byte[][]{pixel}
					))
				)
			);
			SpriteBankCache.write(
				manager,
				fp,
				new SpriteBankCache.BankData(
					bankLoc, packHash,
					List.of(new SpriteBankCache.CachedBankSprite(
						"minecraft:block/stone", 2, 2, 2, 2,
						false, false, 0, 0.0f, null, pixel
					))
				)
			);
			UnihexCacheCodec.write(
				manager,
				fp,
				new UnihexCacheCodec.CachedUnihexTable(
					unihexKey, configHash,
					List.of(new UnihexCacheCodec.CachedUnihexGlyph(
						0x0041, UnihexCacheCodec.KIND_BYTE_8, (byte) 0, (byte) 7, glyphBytes
					))
				)
			);

			try (Layer2Preloader preloader = new Layer2Preloader(
				manager, fp, LoggerFactory.getLogger(Layer2PreloaderTest.class)
			)) {
				preloader.startAsync();

				// Mismatched hash must be rejected (and removes the future cleanly).
				assertTrue(preloader.takePreloadedAtlas(atlasLoc, 0, 1024, packHash ^ 1L).isEmpty());
				assertTrue(preloader.takePreloadedSpriteBank(bankLoc, packHash ^ 1L).isEmpty());
				assertTrue(preloader.takePreloadedUnihex(unihexKey, configHash ^ 1L).isEmpty());
			}

			// Re-run preloader and verify all 3 exact hits succeed.
			try (Layer2Preloader preloader = new Layer2Preloader(
				manager, fp, LoggerFactory.getLogger(Layer2PreloaderTest.class)
			)) {
				preloader.startAsync();

				Optional<AtlasCacheData.CachedAtlasData> atlasOpt =
					preloader.takePreloadedAtlas(atlasLoc, 0, 1024, packHash);
				assertTrue(atlasOpt.isPresent());
				assertEquals(1, atlasOpt.get().sprites().size());
				assertArrayEquals(pixel, atlasOpt.get().sprites().getFirst().mipLevelRgba()[0]);

				Optional<SpriteBankCache.PreloadedBank> bankOpt =
					preloader.takePreloadedSpriteBank(bankLoc, packHash);
				assertTrue(bankOpt.isPresent());
				SpriteBankCache.CachedBankSprite stone = bankOpt.get().takeSprite("minecraft:block/stone");
				assertNotNull(stone);
				assertArrayEquals(pixel, stone.mip0Rgba());

				Optional<UnihexCacheCodec.CachedUnihexTable> unihexOpt =
					preloader.takePreloadedUnihex(unihexKey, configHash);
				assertTrue(unihexOpt.isPresent());
				assertEquals(1, unihexOpt.get().glyphs().size());
				assertArrayEquals(glyphBytes, unihexOpt.get().glyphs().getFirst().rawBytes());
			}

			// All Arena mappings must be deterministically closed so deleting files succeeds.
			String atlasFile = AtlasCacheCodec.fileNameFor(atlasLoc);
			String bankFile = SpriteBankCache.fileNameFor(bankLoc);
			String unihexFile = UnihexCacheCodec.fileNameFor(unihexKey);
			assertTrue(manager.deleteCacheFile(atlasFile));
			assertTrue(manager.deleteCacheFile(bankFile));
			assertTrue(manager.deleteCacheFile(unihexFile));
			assertFalse(Files.exists(manager.resolve(atlasFile)));
			assertFalse(Files.exists(manager.resolve(bankFile)));
			assertFalse(Files.exists(manager.resolve(unihexFile)));
		}
	}
}
