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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.ModpackFingerprint;

final class SpriteBankCacheTest {
	@TempDir
	Path tempDir;

	@Test
	void roundTripsStaticAndAnimatedSpritesConcurrentlyAndUnmapsCleanly() throws IOException {
		String atlas = "minecraft:textures/atlas/blocks.png";
		ModpackFingerprint fp = new ModpackFingerprint(0x1122334455667788L, 0x99AABBCCDDEEFF00L);
		long packHash = 0xCAFEBABE12345678L;

		int spriteCount = 128;
		List<SpriteBankCache.CachedBankSprite> sprites = new ArrayList<>(spriteCount);
		for (int i = 0; i < spriteCount; i++) {
			boolean animated = (i % 7 == 0);
			int origW = 16;
			int origH = animated ? 32 : 16;
			byte[] rgba = new byte[origW * origH * 4];
			for (int b = 0; b < rgba.length; b++) {
				rgba[b] = (byte) ((i * 31 + b * 17) & 0xFF);
			}
			AtlasCacheData.CachedAnimationData anim = animated
				? new AtlasCacheData.CachedAnimationData(1, true, new int[]{0, 1}, new int[]{4, 6})
				: null;
			sprites.add(new SpriteBankCache.CachedBankSprite(
				"test:block/sprite_" + i,
				16,
				16,
				origW,
				origH,
				(i & 1) == 0,
				(i & 2) == 0,
				i % 3,
				0.25f * (i % 4),
				anim,
				rgba
			));
		}

		try (ArenaCacheManager manager = new ArenaCacheManager(this.tempDir)) {
			SpriteBankCache.write(manager, fp, new SpriteBankCache.BankData(atlas, packHash, sprites));
			assertTrue(SpriteBankCache.exists(manager, atlas));

			// Wrong fingerprint and wrong packListHash must be rejected.
			assertTrue(SpriteBankCache.openReader(manager, new ModpackFingerprint(1L, 2L), atlas, packHash).isEmpty());
			assertTrue(SpriteBankCache.openReader(manager, fp, atlas, packHash ^ 1L).isEmpty());

			Optional<SpriteBankCache.Reader> readerOpt = SpriteBankCache.openReader(manager, fp, atlas, packHash);
			assertTrue(readerOpt.isPresent());
			try (SpriteBankCache.Reader reader = readerOpt.get()) {
				assertEquals(spriteCount, reader.size());
				assertNull(reader.readSprite("test:block/missing"));

				IntStream.range(0, spriteCount).parallel().forEach(i -> {
					SpriteBankCache.CachedBankSprite expected = sprites.get(i);
					SpriteBankCache.CachedBankSprite actual = reader.readSprite(expected.spriteId());
					assertNotNull(actual);
					assertEquals(expected.spriteId(), actual.spriteId());
					assertEquals(expected.frameWidth(), actual.frameWidth());
					assertEquals(expected.frameHeight(), actual.frameHeight());
					assertEquals(expected.origWidth(), actual.origWidth());
					assertEquals(expected.origHeight(), actual.origHeight());
					assertEquals(expected.hasTransparent(), actual.hasTransparent());
					assertEquals(expected.hasTranslucent(), actual.hasTranslucent());
					assertEquals(expected.mipStrategyOrdinal(), actual.mipStrategyOrdinal());
					assertEquals(expected.alphaCutoffBias(), actual.alphaCutoffBias());
					assertArrayEquals(expected.mip0Rgba(), actual.mip0Rgba());
					if (expected.animation() == null) {
						assertNull(actual.animation());
					} else {
						assertNotNull(actual.animation());
						assertEquals(expected.animation().frameRowSize(), actual.animation().frameRowSize());
						assertEquals(expected.animation().interpolateFrames(), actual.animation().interpolateFrames());
						assertArrayEquals(expected.animation().frameIndices(), actual.animation().frameIndices());
						assertArrayEquals(expected.animation().frameTimes(), actual.animation().frameTimes());
					}
				});
			}

			// After deterministic close, deleting the bank file must succeed cleanly with no lingering locks.
			String fileName = SpriteBankCache.fileNameFor(atlas);
			assertTrue(manager.deleteCacheFile(fileName));
			assertFalse(Files.exists(manager.resolve(fileName)));
		}
	}
}
