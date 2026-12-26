package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;

class AtlasCacheCodecTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(AtlasCacheCodecTest.class);
	private static final ModpackFingerprint FP = new ModpackFingerprint(0xAAAA1111L, 0xBBBB2222L);
	private static final String ATLAS_LOC = "minecraft:textures/atlas/blocks.png";

	@TempDir
	Path tempDir;

	@Test
	void roundTripsStaticAndAnimatedMultiMipSpritesAndRejectsMismatches() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		byte[] staticMip0 = fillRgba(16 * 16 * 4, (byte) 0x44);
		byte[] staticMip1 = fillRgba(8 * 8 * 4, (byte) 0x55);
		byte[] animMip0 = fillRgba(16 * 32 * 4, (byte) 0x77);
		byte[] animMip1 = fillRgba(8 * 16 * 4, (byte) 0x88);

		AtlasCacheData.CachedSpriteData staticSprite = new AtlasCacheData.CachedSpriteData(
			"minecraft:block/stone", 0, 0, 2, 16, 16, 16, 16, false, false, 0, 0.0f, null,
			new byte[][]{staticMip0, staticMip1}
		);
		AtlasCacheData.CachedSpriteData animSprite = new AtlasCacheData.CachedSpriteData(
			"minecraft:block/water_still", 32, 0, 2, 16, 16, 16, 32, true, true, 1, 0.25f,
			new AtlasCacheData.CachedAnimationData(1, true, new int[]{0, 1}, new int[]{5, 10}),
			new byte[][]{animMip0, animMip1}
		);
		AtlasCacheData.CachedAtlasData atlas = new AtlasCacheData.CachedAtlasData(
			ATLAS_LOC, 64, 64, 1, 4, 4096, 987654321L, List.of(staticSprite, animSprite)
		);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			AtlasCacheCodec.write(manager, FP, atlas);
			String fileName = AtlasCacheCodec.fileNameFor(ATLAS_LOC);
			assertTrue(Files.isRegularFile(manager.resolve(fileName)));

			Optional<AtlasCacheData.CachedAtlasData> loadedOpt =
				AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 4, 4096, 987654321L);
			assertTrue(loadedOpt.isPresent());
			AtlasCacheData.CachedAtlasData loaded = loadedOpt.get();
			assertEquals(ATLAS_LOC, loaded.atlasLocation());
			assertEquals(64, loaded.atlasWidth());
			assertEquals(2, loaded.sprites().size());
			assertArrayEquals(staticMip0, loaded.sprites().get(0).mipLevelRgba()[0]);
			assertArrayEquals(staticMip1, loaded.sprites().get(0).mipLevelRgba()[1]);
			assertNull(loaded.sprites().get(0).animation());
			assertNotNull(loaded.sprites().get(1).animation());
			assertArrayEquals(new int[]{0, 1}, loaded.sprites().get(1).animation().frameIndices());
			assertArrayEquals(new int[]{5, 10}, loaded.sprites().get(1).animation().frameTimes());
			assertArrayEquals(animMip0, loaded.sprites().get(1).mipLevelRgba()[0]);
			assertArrayEquals(animMip1, loaded.sprites().get(1).mipLevelRgba()[1]);

			// Mismatch checks: fingerprint, requestedMipLevel, maxTextureSize, packListHash.
			assertTrue(AtlasCacheCodec.read(manager, new ModpackFingerprint(1L, 2L), ATLAS_LOC, 4, 4096, 987654321L).isEmpty());
			assertTrue(AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 2, 4096, 987654321L).isEmpty());
			assertTrue(AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 4, 8192, 987654321L).isEmpty());
			assertTrue(AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 4, 4096, 111L).isEmpty());

			// Deterministic unmap + delete succeeds immediately.
			assertTrue(manager.deleteCacheFile(fileName));
			assertFalse(Files.exists(manager.resolve(fileName)));
		}
	}

	@Test
	void deferredDfuControllerDefersOnceAndRunsAsync() throws InterruptedException {
		DeferredDfuController controller = new DeferredDfuController();
		LayerState state = new LayerState();

		assertTrue(controller.shouldDefer(state));
		controller.deferTypes(Set.of("LEVEL_SUMMARY"));
		assertTrue(controller.wasDeferred());
		assertEquals(1, controller.deferredTypeCount());

		CountDownLatch ran = new CountDownLatch(1);
		controller.triggerDeferredOptimizationAsync(types -> {
			if (types.contains("LEVEL_SUMMARY")) {
				ran.countDown();
			}
		}, LOGGER);
		assertTrue(ran.await(5, TimeUnit.SECONDS));
		assertFalse(controller.shouldDefer(state));

		state.enable(LayerId.LAYER_2_ATLAS);
		assertFalse(controller.shouldDefer(state), "Once triggered, DFU deferral remains inactive");
	}

	@Test
	void roundTripsFiveMipLevelAnimatedAtlasLosslessly() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache-mip4");
		byte[][] animMips = new byte[5][];
		for (int level = 0; level < 5; level++) {
			int w = Math.max(1, 16 >> level);
			int h = Math.max(1, 32 >> level);
			animMips[level] = fillRgba(w * h * 4, (byte) (0x20 + level * 17));
		}
		AtlasCacheData.CachedSpriteData sprite = new AtlasCacheData.CachedSpriteData(
			"minecraft:block/portal", 0, 0, 0, 16, 16, 16, 32, true, true, 0, 0.0f,
			new AtlasCacheData.CachedAnimationData(1, true, new int[]{0, 1}, new int[]{4, 6}),
			animMips
		);
		AtlasCacheData.CachedAtlasData atlas = new AtlasCacheData.CachedAtlasData(
			ATLAS_LOC, 2048, 2048, 4, 4, 4096, 123456789L, List.of(sprite)
		);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			AtlasCacheCodec.write(manager, FP, atlas);
			Optional<AtlasCacheData.CachedAtlasData> loadedOpt =
				AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 4, 4096, 123456789L);
			assertTrue(loadedOpt.isPresent());
			AtlasCacheData.CachedAtlasData loaded = loadedOpt.get();
			assertEquals(4, loaded.finalMipLevel());
			assertEquals(1, loaded.sprites().size());
			byte[][] loadedMips = loaded.sprites().get(0).mipLevelRgba();
			assertEquals(5, loadedMips.length);
			for (int level = 0; level < 5; level++) {
				assertArrayEquals(animMips[level], loadedMips[level]);
			}
			assertNotNull(loaded.sprites().get(0).animation());
			assertArrayEquals(new int[]{0, 1}, loaded.sprites().get(0).animation().frameIndices());
			assertArrayEquals(new int[]{4, 6}, loaded.sprites().get(0).animation().frameTimes());
		}
	}

	@Test
	void parallelDecompressionRoundTripsManySpritesLosslessly() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache-parallel");
		int count = 48;
		List<AtlasCacheData.CachedSpriteData> sprites = new java.util.ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			byte[] mip0 = fillRgba(8 * 8 * 4, (byte) (i * 5));
			sprites.add(new AtlasCacheData.CachedSpriteData(
				"minecraft:block/sprite_" + i, i * 8, 0, 0, 8, 8, 8, 8,
				(i % 2) == 0, (i % 3) == 0, 0, 0.0f, null, new byte[][]{mip0}
			));
		}
		AtlasCacheData.CachedAtlasData atlas = new AtlasCacheData.CachedAtlasData(
			ATLAS_LOC, 512, 64, 0, 0, 4096, 555666L, sprites
		);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			AtlasCacheCodec.write(manager, FP, atlas);
			Optional<AtlasCacheData.CachedAtlasData> loadedOpt =
				AtlasCacheCodec.read(manager, FP, ATLAS_LOC, 0, 4096, 555666L);
			assertTrue(loadedOpt.isPresent());
			AtlasCacheData.CachedAtlasData loaded = loadedOpt.get();
			assertEquals(count, loaded.sprites().size());
			for (int i = 0; i < count; i++) {
				assertEquals("minecraft:block/sprite_" + i, loaded.sprites().get(i).spriteId());
				assertArrayEquals(sprites.get(i).mipLevelRgba()[0], loaded.sprites().get(i).mipLevelRgba()[0]);
			}
		}
	}

	@Test
	void roundTripsGuiScalingMetadata() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache-gui");
		byte[] mip0 = fillRgba(16 * 16 * 4, (byte) 0x33);
		List<AtlasCacheData.CachedSpriteData> sprites = List.of(
			new AtlasCacheData.CachedSpriteData("minecraft:gui/none", 0, 0, 0, 16, 16, 16, 16, true, false, 0, 0.0f, null, null, new byte[][]{mip0}),
			new AtlasCacheData.CachedSpriteData("minecraft:gui/stretch", 16, 0, 0, 16, 16, 16, 16, true, false, 0, 0.0f, null,
				AtlasCacheData.CachedGuiScaling.stretch(), new byte[][]{mip0}),
			new AtlasCacheData.CachedSpriteData("minecraft:gui/tile", 32, 0, 0, 16, 16, 16, 16, true, false, 0, 0.0f, null,
				AtlasCacheData.CachedGuiScaling.tile(16, 16), new byte[][]{mip0}),
			new AtlasCacheData.CachedSpriteData("minecraft:gui/nineslice", 48, 0, 0, 16, 16, 16, 16, true, false, 0, 0.0f, null,
				AtlasCacheData.CachedGuiScaling.nineSlice(20, 20, 2, 3, 4, 5, true), new byte[][]{mip0})
		);
		AtlasCacheData.CachedAtlasData atlas = new AtlasCacheData.CachedAtlasData(
			"minecraft:textures/atlas/gui.png", 64, 16, 0, 0, 4096, 777L, sprites
		);
		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			AtlasCacheCodec.write(manager, FP, atlas);
			Optional<AtlasCacheData.CachedAtlasData> loadedOpt =
				AtlasCacheCodec.read(manager, FP, "minecraft:textures/atlas/gui.png", 0, 4096, 777L);
			assertTrue(loadedOpt.isPresent());
			List<AtlasCacheData.CachedSpriteData> out = loadedOpt.get().sprites();
			assertNull(out.get(0).guiScaling());
			assertEquals(AtlasCacheData.CachedGuiScaling.stretch(), out.get(1).guiScaling());
			assertEquals(AtlasCacheData.CachedGuiScaling.tile(16, 16), out.get(2).guiScaling());
			assertEquals(AtlasCacheData.CachedGuiScaling.nineSlice(20, 20, 2, 3, 4, 5, true), out.get(3).guiScaling());
		}
	}

	private static byte[] fillRgba(int len, byte seed) {
		byte[] out = new byte[len];
		for (int i = 0; i < len; i += 4) {
			out[i] = seed;
			out[i + 1] = (byte) (seed + 1);
			out[i + 2] = (byte) (seed + 2);
			out[i + 3] = (byte) 0xFF;
		}
		return out;
	}
}
