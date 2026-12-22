package shroototem.warpthread.layer4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.ModpackFingerprint;

class ModelBinaryCacheTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(ModelBinaryCacheTest.class);
	private static final ModpackFingerprint FP = new ModpackFingerprint(0xCAFE0001L, 0xBABE0002L);

	@TempDir
	Path tempDir;

	@Test
	void roundTripsModelsWithConcurrentLazyLookupsAndCleanDelete() throws Exception {
		Path cacheDir = this.tempDir.resolve("cache");
		ModelCacheData.CachedSimpleModelData stone = sampleModel("minecraft:stone#0", true);
		ModelCacheData.CachedSimpleModelData dirt = sampleModel("minecraft:dirt#0", false);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			try (ModelBinaryCache writer = new ModelBinaryCache(manager, FP, LOGGER)) {
				writer.recordAsync(stone);
				writer.recordAsync(dirt);
				assertTrue(writer.flushNow());
			}

			assertTrue(Files.isRegularFile(manager.resolve(ArenaCacheManager.MODEL_CACHE_FILE)));

			try (ModelBinaryCache wrongFp = new ModelBinaryCache(manager, new ModpackFingerprint(9L, 9L), LOGGER)) {
				assertFalse(wrongFp.tryLoad());
			}

			try (ModelBinaryCache reader = new ModelBinaryCache(manager, FP, LOGGER)) {
				assertTrue(reader.tryLoad());
				assertEquals(2, reader.cachedCount());
				assertTrue(reader.get("minecraft:missing#0").isEmpty());

				ExecutorService pool = Executors.newFixedThreadPool(8);
				List<Future<Boolean>> futures = new ArrayList<>();
				for (int i = 0; i < 8; i++) {
					futures.add(pool.submit(() -> {
						for (int j = 0; j < 25; j++) {
							Optional<ModelCacheData.CachedSimpleModelData> s = reader.get("minecraft:stone#0");
							Optional<ModelCacheData.CachedSimpleModelData> d = reader.get("minecraft:dirt#0");
							if (s.isEmpty() || d.isEmpty()) {
								return false;
							}
							if (!s.get().equals(stone) || !d.get().equals(dirt)) {
								return false;
							}
						}
						return true;
					}));
				}
				for (Future<Boolean> f : futures) {
					assertTrue(f.get(10, TimeUnit.SECONDS));
				}
				pool.shutdown();
				assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
				assertTrue(reader.binaryCacheHits() >= 400L);
			}

			assertTrue(manager.deleteCacheFile(ArenaCacheManager.MODEL_CACHE_FILE));
			assertFalse(Files.exists(manager.resolve(ArenaCacheManager.MODEL_CACHE_FILE)));
		}
	}

	@Test
	void recordAsyncSkipsAlreadyCachedKeysAfterTryLoad() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache-skip-existing");
		ModelCacheData.CachedSimpleModelData stone = sampleModel("minecraft:stone#0", true);
		ModelCacheData.CachedSimpleModelData oak = sampleModel("minecraft:oak_planks#0", false);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			try (ModelBinaryCache writer = new ModelBinaryCache(manager, FP, LOGGER)) {
				writer.recordAsync(stone);
				assertTrue(writer.flushNow());
			}
			try (ModelBinaryCache reader = new ModelBinaryCache(manager, FP, LOGGER)) {
				assertTrue(reader.tryLoad());
				assertTrue(reader.containsKey("minecraft:stone#0"));
				assertFalse(reader.containsKey("minecraft:oak_planks#0"));

				reader.recordAsync(stone);
				assertEquals(0L, reader.serializedCount());
				assertFalse(reader.flushNow());

				reader.recordAsync(oak);
				assertEquals(1L, reader.serializedCount());
				assertTrue(reader.containsKey("minecraft:oak_planks#0"));
				assertTrue(reader.flushNow());

				reader.recordReconstructSuccess();
				reader.recordReconstructSuccess();
				reader.recordReconstructFailure();
				assertEquals(2L, reader.reconstructSuccesses());
				assertEquals(1L, reader.reconstructFailures());
				String stats = reader.formatStats();
				assertTrue(stats.contains("reconstructed=2"));
				assertTrue(stats.contains("reconFailed=1"));
			}
		}
	}

	private static ModelCacheData.CachedSimpleModelData sampleModel(String stateKey, boolean ao) {
		ModelCacheData.CachedQuadData culled = new ModelCacheData.CachedQuadData(
			0f, 0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 0f,
			10L, 20L, 30L, 40L,
			(byte) 2, (byte) 2,
			"minecraft:textures/atlas/blocks.png", "minecraft:block/stone",
			(byte) 0, ModelCacheData.RENDER_TYPE_CUTOUT_BLOCK_ITEM, -1, true, 0
		);
		ModelCacheData.CachedQuadData unculled = new ModelCacheData.CachedQuadData(
			0f, 1f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 0f,
			100L, 200L, 300L, 400L,
			(byte) 1, (byte) -1,
			"minecraft:textures/atlas/blocks.png", "minecraft:block/dirt",
			(byte) 1, ModelCacheData.RENDER_TYPE_TRANSLUCENT_BLOCK_ITEM, 2, false, 7
		);
		return new ModelCacheData.CachedSimpleModelData(
			stateKey, ao, "minecraft:textures/atlas/blocks.png", "minecraft:block/stone", false, List.of(culled, unculled)
		);
	}
}
