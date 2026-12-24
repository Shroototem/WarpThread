package shroototem.warpthread.layer3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;

class ClassPrefetchTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(ClassPrefetchTest.class);
	private static final ModpackFingerprint FP = new ModpackFingerprint(77L, 88L);

	static volatile boolean CLINIT_RAN = false;

	static final class PrefetchProbeTarget {
		static {
			CLINIT_RAN = true;
		}
	}

	@TempDir
	Path tempDir;

	@Test
	void guardEnforcesCoreCountAgentDetectionAndWorkerFormula() {
		assertFalse(ClassPrefetchGuard.evaluateEnvironment(1, List.of()).allowed());
		assertFalse(ClassPrefetchGuard.evaluateEnvironment(2, List.of()).allowed());
		assertFalse(ClassPrefetchGuard.evaluateEnvironment(3, List.of()).allowed());

		assertTrue(ClassPrefetchGuard.evaluateEnvironment(4, List.of()).allowed());
		assertEquals(2, ClassPrefetchGuard.evaluateEnvironment(4, List.of()).workerThreads());
		assertEquals(4, ClassPrefetchGuard.evaluateEnvironment(6, List.of()).workerThreads());
		assertEquals(4, ClassPrefetchGuard.evaluateEnvironment(16, List.of()).workerThreads());

		assertFalse(ClassPrefetchGuard.evaluateEnvironment(8, List.of("-javaagent:/tmp/agent.jar")).allowed());
		assertFalse(ClassPrefetchGuard.evaluateEnvironment(8, List.of("-agentlib:jdwp=transport=dt_socket")).allowed());
		assertFalse(ClassPrefetchGuard.evaluateEnvironment(8, List.of("-agentpath:/tmp/profiler.so")).allowed());
	}

	@Test
	void classOrderCacheFiltersDeduplicatesPersistsAndDeletesCleanly() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		List<String> input = List.of(
			"java.lang.String",
			"org.spongepowered.asm.mixin.Mixins",
			"shroototem.warpthread.WarpThread",
			"net.minecraft.world.item.Items$$Lambda$1",
			"net.minecraft.world.level.block.Blocks",
			"net.minecraft.world.level.block.Blocks",
			"com.example.mod.Feature"
		);

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			ClassOrderCache.write(manager, FP, input);
			Optional<List<String>> loaded = ClassOrderCache.read(manager);
			assertTrue(loaded.isPresent());
			assertEquals(
				List.of("net.minecraft.world.level.block.Blocks", "com.example.mod.Feature"),
				loaded.get()
			);
			assertTrue(manager.deleteCacheFile(ArenaCacheManager.CLASS_ORDER_FILE));
			assertFalse(Files.exists(manager.resolve(ArenaCacheManager.CLASS_ORDER_FILE)));
		}
	}

	@Test
	void prefetchLoadsClassWithoutRunningStaticInitializer() {
		CLINIT_RAN = false;
		String probeName = PrefetchProbeTarget.class.getName();
		ClassPrefetchService.PrefetchOutcome outcome = ClassPrefetchService.prefetchForTest(
			List.of(probeName, "does.not.exist.FakeClass"),
			ClassPrefetchTest.class.getClassLoader(),
			2
		);
		assertEquals(1L, outcome.loaded());
		assertEquals(1L, outcome.failed());
		assertFalse(CLINIT_RAN, "Class.forName(name, false, cl) must NOT execute <clinit>");
	}

	@Test
	void excludesMixinExtrasMixinSquaredAndDynamicExclusionsFromRecording() throws IOException {
		assertFalse(ClassOrderCache.isEligibleForPrefetch("com.llamalad7.mixinextras.MixinExtrasBootstrap"));
		assertFalse(ClassOrderCache.isEligibleForPrefetch("com.bawnorton.mixinsquared.MixinSquaredBootstrap"));

		Path cacheDir = this.tempDir.resolve("prefetch-exclusions");
		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			LayerState state = new LayerState();
			ClassPrefetchService service = ClassPrefetchService.initialize(manager, FP, state, LOGGER);
			if (service == null) {
				// On hosts with <4 logical cores or attached JVM agents, prefetch auto-disables.
				return;
			}
			try {
				service.setExclusions(
					Set.of("com.example.mixin", "com/example/plugin"),
					Set.of("com/example/ExcludedTarget")
				);
				service.recordLoadedClass("com.example.mixin.MyMixin");
				service.recordLoadedClass("com.example.plugin.MyPlugin");
				service.recordLoadedClass("com.example.ExcludedTarget");
				service.recordLoadedClass("com.llamalad7.mixinextras.injector.WrapWithCondition");
				service.recordLoadedClass("com.bawnorton.mixinsquared.TargetHandler");
				service.recordLoadedClass("com.example.AllowedClass");
				assertEquals(1, service.recordedCount());
			} finally {
				service.close();
			}
		}
	}

	@Test
	void keptListOnlyChangesWhenItPaysOff() {
		List<String> old = List.of("a.A", "a.B", "a.C");
		assertTrue(ClassPrefetchService.updatedOrder(old, Set.of(), List.of("a.B", "a.New")).isEmpty());
		assertEquals(
			Optional.of(List.of("a.A", "a.C", "a.New")),
			ClassPrefetchService.updatedOrder(old, Set.of("a.B"), List.of("a.C", "a.New"))
		);
		assertEquals(Optional.of(List.of("a.A")), ClassPrefetchService.updatedOrder(List.of(), Set.of(), List.of("a.A")));
	}
}
