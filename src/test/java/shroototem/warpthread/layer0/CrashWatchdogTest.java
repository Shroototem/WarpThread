package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class CrashWatchdogTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(CrashWatchdogTest.class);
	private static final ModpackFingerprint FP = new ModpackFingerprint(11L, 22L);

	@TempDir
	Path tempDir;

	@Test
	void cleanBootCreatesAndDeletesMarkerWithoutRecovery() {
		Path cacheDir = this.tempDir.resolve("cache");
		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			LayerState state = new LayerState();
			CrashWatchdog watchdog = new CrashWatchdog(cacheDir, LOGGER);

			CrashWatchdog.RecoveryReport report1 = watchdog.beginBoot(state, cacheManager, FP);
			assertFalse(report1.previousCrashDetected());
			assertEquals(0, report1.consecutiveCrashes());
			assertTrue(Files.exists(watchdog.markerPath()));
			assertTrue(state.isEnabled(LayerId.LAYER_1_VFS));

			watchdog.markBootSucceeded();
			assertFalse(Files.exists(watchdog.markerPath()));

			LayerState state2 = new LayerState();
			CrashWatchdog watchdog2 = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport report2 = watchdog2.beginBoot(state2, cacheManager, FP);
			assertFalse(report2.previousCrashDetected());
			assertTrue(state2.isEnabled(LayerId.LAYER_1_VFS));
		}
	}

	@Test
	void singleCrashUnmapsAndInvalidatesOnlyCrashedLayerCaches() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			cacheManager.writeBytesAtomically(ArenaCacheManager.VFS_INDEX_FILE, "cached-index".getBytes(StandardCharsets.UTF_8));
			cacheManager.writeBytesAtomically(ArenaCacheManager.HOT_ASSETS_FILE, "cached-hot".getBytes(StandardCharsets.UTF_8));
			cacheManager.writeBytesAtomically(ArenaCacheManager.MODEL_CACHE_FILE, "cached-models".getBytes(StandardCharsets.UTF_8));
			MappedCacheFile openIndex = cacheManager.openMapped(ArenaCacheManager.VFS_INDEX_FILE);
			assertTrue(openIndex.isOpen());

			// Boot 1 records LAYER_1_VFS and never calls markBootSucceeded().
			LayerState boot1State = new LayerState();
			CrashWatchdog boot1 = new CrashWatchdog(cacheDir, LOGGER);
			boot1.beginBoot(boot1State, cacheManager, FP);
			boot1.recordActiveLayer(LayerId.LAYER_1_VFS);
			assertTrue(Files.exists(boot1.markerPath()));

			// Boot 2 detects incomplete boot and bypasses ONLY LAYER_1_VFS.
			LayerState boot2State = new LayerState();
			CrashWatchdog boot2 = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport report = boot2.beginBoot(boot2State, cacheManager, FP);

			assertTrue(report.previousCrashDetected());
			assertEquals(LayerId.LAYER_1_VFS, report.crashedLayer());
			assertEquals(1, report.consecutiveCrashes());
			assertFalse(report.allOptimizationsDisabled());
			assertFalse(openIndex.isOpen(), "Open arena mapping must be closed before deleting cache files");
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.VFS_INDEX_FILE)));
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.HOT_ASSETS_FILE)));
			assertTrue(Files.exists(cacheManager.resolve(ArenaCacheManager.MODEL_CACHE_FILE)));
			assertFalse(boot2State.isEnabled(LayerId.LAYER_1_VFS));
			assertTrue(boot2State.isEnabled(LayerId.LAYER_4_MODELS));
			assertTrue(boot2State.isEnabled(LayerId.LAYER_0_CORE));
			assertTrue(Files.exists(boot2.markerPath()));
		}
	}

	@Test
	void twoConsecutiveCrashesDisableAllOptimizationLayersAndClearAllCaches() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			cacheManager.writeBytesAtomically(ArenaCacheManager.MODEL_CACHE_FILE, "models".getBytes(StandardCharsets.UTF_8));
			cacheManager.writeBytesAtomically(ArenaCacheManager.CLASS_ORDER_FILE, "order".getBytes(StandardCharsets.UTF_8));

			CrashWatchdog boot1 = new CrashWatchdog(cacheDir, LOGGER);
			boot1.beginBoot(new LayerState(), cacheManager, FP);

			CrashWatchdog boot2 = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport r2 = boot2.beginBoot(new LayerState(), cacheManager, FP);
			assertEquals(1, r2.consecutiveCrashes());
			assertFalse(r2.allOptimizationsDisabled());

			LayerState boot3State = new LayerState();
			CrashWatchdog boot3 = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport r3 = boot3.beginBoot(boot3State, cacheManager, FP);
			assertTrue(r3.previousCrashDetected());
			assertEquals(2, r3.consecutiveCrashes());
			assertTrue(r3.allOptimizationsDisabled());
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.MODEL_CACHE_FILE)));
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.CLASS_ORDER_FILE)));
			assertTrue(boot3State.isEnabled(LayerId.LAYER_0_CORE));
			for (LayerId layer : LayerId.values()) {
				if (layer != LayerId.LAYER_0_CORE) {
					assertFalse(boot3State.isEnabled(layer), layer + " must be disabled after 2 consecutive crashes");
				}
			}
		}
	}

	@Test
	void corruptMarkerRecoversGracefully() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		Files.createDirectories(cacheDir);
		Path marker = cacheDir.resolve(ArenaCacheManager.BOOT_MARKER_FILE);
		Files.writeString(marker, "not=valid\ncorrupt@@@line\nconsecutive_crashes=nan\nactive_layer=UNKNOWN\n", StandardCharsets.UTF_8);

		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			LayerState state = new LayerState();
			CrashWatchdog watchdog = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport report = watchdog.beginBoot(state, cacheManager, FP);

			assertTrue(report.previousCrashDetected());
			assertEquals(LayerId.LAYER_1_VFS, report.crashedLayer());
			assertFalse(state.isEnabled(LayerId.LAYER_1_VFS));
			assertTrue(state.isEnabled(LayerId.LAYER_0_CORE));
		}
	}

	@Test
	void changedFingerprintAfterIncompleteBootResetsWatchdogAndClearsCaches() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			cacheManager.writeBytesAtomically(ArenaCacheManager.BYTECODE_CACHE_FILE, "bc".getBytes(StandardCharsets.UTF_8));
			cacheManager.writeBytesAtomically(ArenaCacheManager.MODEL_CACHE_FILE, "models".getBytes(StandardCharsets.UTF_8));

			CrashWatchdog boot1 = new CrashWatchdog(cacheDir, LOGGER);
			boot1.beginBoot(new LayerState(), cacheManager, FP);
			assertTrue(Files.exists(boot1.markerPath()));

			ModpackFingerprint updatedFp = new ModpackFingerprint(33L, 44L);
			LayerState boot2State = new LayerState();
			CrashWatchdog boot2 = new CrashWatchdog(cacheDir, LOGGER);
			CrashWatchdog.RecoveryReport report = boot2.beginBoot(boot2State, cacheManager, updatedFp);

			assertFalse(report.previousCrashDetected());
			assertEquals(0, report.consecutiveCrashes());
			assertFalse(report.allOptimizationsDisabled());
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.BYTECODE_CACHE_FILE)));
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.MODEL_CACHE_FILE)));
			for (LayerId layer : LayerId.values()) {
				assertTrue(boot2State.isEnabled(layer), layer + " must remain enabled when fingerprint changed");
			}
			assertTrue(Files.exists(boot2.markerPath()));
		}
	}
}
