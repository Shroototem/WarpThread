package shroototem.warpthread;

import com.mojang.datafixers.DSL;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.util.datafix.DataFixers;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.VersionInfo;
import net.neoforged.neoforgespi.locating.IModFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.BootHistory;
import shroototem.warpthread.layer0.CrashWatchdog;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer0.ModpackFingerprinter;
import shroototem.warpthread.layer0.StartupPhase;
import shroototem.warpthread.layer0.StartupProfiler;
import shroototem.warpthread.layer1.VfsIndexBuilder;
import shroototem.warpthread.layer1.VfsService;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.DeferredDfuController;
import shroototem.warpthread.layer2.LazyBlockStateStats;
import shroototem.warpthread.layer3.NeoForgeClassPreloader;
import shroototem.warpthread.layer4.ModelBinaryCache;

public final class WarpThreadRuntime {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);
	private static final StartupProfiler PROFILER = new StartupProfiler();
	private static final LayerState LAYER_STATE = new LayerState();
	private static final DeferredDfuController DEFERRED_DFU = new DeferredDfuController();
	private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
	private static final AtomicBoolean BOOT_COMPLETED = new AtomicBoolean(false);
	private static final AtomicBoolean SHUTDOWN_STARTED = new AtomicBoolean(false);
	private static final AtomicBoolean RELOAD_SEEN = new AtomicBoolean(false);
	private static final AtomicBoolean DFU_WARMUP_STARTED = new AtomicBoolean(false);

	private static volatile ArenaCacheManager cacheManager;
	private static volatile CrashWatchdog crashWatchdog;
	private static volatile ModpackFingerprint currentFingerprint;
	private static volatile VfsService vfsService;
	private static volatile AtlasCacheService atlasCacheService;
	private static volatile ModelBinaryCache modelBinaryCache;
	private static volatile NeoForgeClassPreloader classPreloader;
	private static volatile long preBootUptimeMs = -1L;

	private WarpThreadRuntime() {
	}

	public static StartupProfiler profiler() {
		return PROFILER;
	}

	public static LayerState layerState() {
		return LAYER_STATE;
	}

	public static DeferredDfuController deferredDfu() {
		return DEFERRED_DFU;
	}

	public static VfsService vfsService() {
		return vfsService;
	}

	public static AtlasCacheService atlasCacheService() {
		return atlasCacheService;
	}

	public static ModelBinaryCache modelBinaryCache() {
		return modelBinaryCache;
	}

	public static ModpackFingerprint currentFingerprint() {
		return currentFingerprint;
	}

	public static boolean isBootCompleted() {
		return BOOT_COMPLETED.get();
	}

	public static void recordPreBootUptime() {
		if (preBootUptimeMs < 0L) {
			preBootUptimeMs = ManagementFactory.getRuntimeMXBean().getUptime();
		}
	}

	public static CompletableFuture<Void> deferAndWarmDfuFromMain(Set<?> types) {
		DEFERRED_DFU.deferTypes(types);
		startDfuWarmupIfEnabled();
		return CompletableFuture.completedFuture(null);
	}

	public static void startDfuWarmupIfEnabled() {
		if (!LAYER_STATE.isEnabled(LayerId.LAYER_2_ATLAS) || !DFU_WARMUP_STARTED.compareAndSet(false, true)) {
			return;
		}
		Thread worker = new Thread(() -> {
			long t0 = System.nanoTime();
			try {
				DataFixers.getDataFixer();
				DataFixers.getFileFixer();
				double ms = (System.nanoTime() - t0) / 1_000_000.0;
				DEFERRED_DFU.recordWarmupMillis(ms);
				LOGGER.info("[WarpThread] Async DataFixers pre-warm completed in {} ms.",
					String.format(Locale.ROOT, "%.1f", ms));
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Async DataFixers pre-warm failed (non-fatal): {}", t.getMessage());
			}
		}, "WarpThread-DfuWarmup");
		worker.setDaemon(true);
		worker.setPriority(Thread.NORM_PRIORITY);
		worker.start();
	}

	public static void initializePreLaunch() {
		if (!INITIALIZED.compareAndSet(false, true)) {
			return;
		}
		long preBoot = preBootUptimeMs >= 0L ? preBootUptimeMs : ManagementFactory.getRuntimeMXBean().getUptime();
		PROFILER.recordDurationMillis(StartupPhase.JVM_PRE_BOOT, preBoot);
		PROFILER.beginPhaseOnce(StartupPhase.TOTAL_BOOT);
		PROFILER.beginPhaseOnce(StartupPhase.PRE_LAUNCH);

		// NeoForge FML 11.0.15 uses JPMS TransformingClassLoader + ClassProcessorSet;
		// Wave 4 showed Layer 3 class preloading adds lock contention on Main Pre-Bootstrap / RegistryInit.
		LAYER_STATE.disable(LayerId.LAYER_3_PREFETCH, "FML TransformingClassLoader lock contention");
		LAYER_STATE.disable(LayerId.LAYER_5_BYTECODE, "FML ClassProcessor pipeline");

		try {
			Path gameDir = FMLPaths.GAMEDIR.get().toAbsolutePath().normalize();
			Path cacheDir = gameDir.resolve(".cache").resolve(WarpThread.MOD_ID);
			Path modsDir = FMLPaths.MODSDIR.get().toAbsolutePath().normalize();
			Path resourcePacksDir = gameDir.resolve("resourcepacks");
			Path configDir = FMLPaths.CONFIGDIR.get().toAbsolutePath().normalize();

			String mcVersion = "26.1.2";
			String loaderVersion = "neoforge-unknown";
			FMLLoader fmlLoader = FMLLoader.getCurrentOrNull();
			if (fmlLoader != null) {
				VersionInfo info = fmlLoader.getVersionInfo();
				if (info != null) {
					mcVersion = info.mcVersion();
					loaderVersion = "neoforge-" + info.neoForgeVersion();
				}
				LoadingModList modList = fmlLoader.getLoadingModList();
				if (modList != null && modList.getModFileById("modernfix") != null) {
					LAYER_STATE.disable(LayerId.LAYER_4_MODELS, "ModernFix present (yielding model baking to ModernFix)");
					LOGGER.info("[WarpThread] ModernFix detected; yielding Layer 4 model baking to ModernFix.");
				}
			}
			String javaVersion = Runtime.version().toString();
			Set<String> mixinPluginModIds = LAYER_STATE.isEnabled(LayerId.LAYER_5_BYTECODE)
				? ModpackFingerprinter.detectMixinPluginModIds()
				: Set.of();

			ArenaCacheManager manager = new ArenaCacheManager(cacheDir);
			cacheManager = manager;
			Runtime.getRuntime().addShutdownHook(new Thread(WarpThreadRuntime::shutdown, "WarpThread-Shutdown"));

			// Invalidate caches strictly when the mod list (or MC/NeoForge/Java/schema version) changes.
			ModpackFingerprint fingerprint = ModpackFingerprinter.compute(new FingerprintInputs(
				mcVersion,
				loaderVersion,
				javaVersion,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				modsDir,
				null,
				null,
				Set.of()
			));
			currentFingerprint = fingerprint;

			CrashWatchdog watchdog = new CrashWatchdog(cacheDir, LOGGER);
			crashWatchdog = watchdog;
			CrashWatchdog.RecoveryReport recovery = watchdog.beginBoot(LAYER_STATE, manager, fingerprint);

			if (recovery.previousCrashDetected()) {
				LOGGER.warn("[WarpThread] Crash recovery completed (crashedLayer={}, consecutiveCrashes={}, allDisabled={}).",
					recovery.crashedLayer(), recovery.consecutiveCrashes(), recovery.allOptimizationsDisabled());
			}

			Path fpFile = manager.resolve(ArenaCacheManager.FINGERPRINT_FILE);
			ModpackFingerprint stored = ModpackFingerprint.load(fpFile).orElse(null);
			boolean fingerprintMismatch = !fingerprint.equals(stored);
			if (fingerprintMismatch) {
				if (stored != null) {
					LOGGER.info("[WarpThread] Modpack fingerprint changed ({} -> {}); rebuilding caches.",
						stored.toHex(), fingerprint.toHex());
				}
				manager.invalidateAllDataCaches();
				fingerprint.save(fpFile);
			}

			if (LAYER_STATE.isEnabled(LayerId.LAYER_1_VFS)) {
				initializeLayer1(manager, fingerprint, modsDir, resourcePacksDir, fingerprintMismatch);
			} else {
				LOGGER.info("[WarpThread] Layer 1 VFS disabled: {}",
					LAYER_STATE.getDisableReason(LayerId.LAYER_1_VFS).orElse("disabled"));
			}

			if (LAYER_STATE.isEnabled(LayerId.LAYER_2_ATLAS)) {
				atlasCacheService = new AtlasCacheService(manager, fingerprint, LAYER_STATE, LOGGER);
			}

			if (LAYER_STATE.isEnabled(LayerId.LAYER_4_MODELS)) {
				ModelBinaryCache modelCache = new ModelBinaryCache(manager, fingerprint, LOGGER);
				boolean loadedModels = modelCache.tryLoad();
				modelBinaryCache = modelCache;
				LOGGER.info("[WarpThread] Layer 4 Model Cache ready (loaded={}).", loadedModels ? modelCache.cachedCount() : 0);
			}

			if (LAYER_STATE.isEnabled(LayerId.LAYER_3_PREFETCH)) {
				NeoForgeClassPreloader preloader = new NeoForgeClassPreloader();
				classPreloader = preloader;
				preloader.startAsync(LOGGER);
			}

			watchdog.recordActiveLayer(CrashWatchdog.highestActiveLayer(LAYER_STATE));
			LOGGER.info("[WarpThread] NeoForge early init complete (Layers 0/1/2/4 active; Layers 3 & 5 skipped on FML pipeline).");
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Unexpected error during early init; falling back to vanilla startup.", t);
			LAYER_STATE.disableAllOptimizations("early init failure: " + t.getMessage());
			closeResourcesQuietly();
		} finally {
			PROFILER.endPhaseOnce(StartupPhase.PRE_LAUNCH);
			PROFILER.beginPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		}
	}

	private static void initializeLayer1(
		ArenaCacheManager manager,
		ModpackFingerprint fingerprint,
		Path modsDir,
		Path resourcePacksDir,
		boolean forceRebuild
	) {
		try {
			boolean needsRebuild = forceRebuild
				|| !Files.isRegularFile(manager.resolve(ArenaCacheManager.VFS_INDEX_FILE));

			if (!needsRebuild) {
				try {
					vfsService = VfsService.openFromCache(manager, fingerprint, LAYER_STATE, LOGGER);
					LOGGER.info("[WarpThread] Layer 1 VFS loaded from cache (fingerprint={}, archives={}, entries={}).",
						fingerprint.toHex(), vfsService.index().archiveCount(), vfsService.index().entryCount());
					return;
				} catch (Throwable t) {
					LOGGER.warn("[WarpThread] Cached VFS index invalid ({}); rebuilding.", t.getMessage());
					needsRebuild = true;
				}
			}

			if (needsRebuild) {
				long vfsStartNanos = System.nanoTime();
				manager.invalidateLayerCaches(LayerId.LAYER_1_VFS);
				List<Path> extraArchives = collectNeoForgeModJars();
				VfsIndexBuilder.BuildResult result = VfsIndexBuilder.build(
					manager, fingerprint, modsDir, resourcePacksDir, extraArchives, LOGGER
				);
				vfsService = VfsService.openFromCache(manager, fingerprint, LAYER_STATE, LOGGER);
				double vfsMs = (System.nanoTime() - vfsStartNanos) / 1_000_000.0;
				LOGGER.info(
					"[WarpThread] Layer 1 VFS built in {} ms (fingerprint={}, archives={}, entries={}, hotAssets={}, hotBytes={}, extraJars={}).",
					String.format(Locale.ROOT, "%.1f", vfsMs),
					fingerprint.toHex(),
					result.archiveCount(),
					result.entryCount(),
					result.hotAssetCount(),
					result.hotAssetBytes(),
					extraArchives.size()
				);
			}
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Failed to initialize Layer 1 VFS; falling back to vanilla pack access.", t);
			closeVfsQuietly();
			LAYER_STATE.disable(LayerId.LAYER_1_VFS, "Layer 1 init failed: " + t.getMessage());
		}
	}

	private static List<Path> collectNeoForgeModJars() {
		List<Path> jars = new ArrayList<>();
		try {
			FMLLoader fmlLoader = FMLLoader.getCurrentOrNull();
			LoadingModList modList = fmlLoader != null ? fmlLoader.getLoadingModList() : null;
			if (modList != null) {
				for (IModFile modFile : modList.getAllModFiles()) {
					if (modFile == null) {
						continue;
					}
					Path path = modFile.getFilePath();
					if (path != null && Files.isRegularFile(path)) {
						Path namePath = path.getFileName();
						if (namePath != null) {
							String lower = namePath.toString().toLowerCase(Locale.ROOT);
							if (lower.endsWith(".jar") || lower.endsWith(".zip")) {
								jars.add(path.toAbsolutePath().normalize());
							}
						}
					}
				}
			}
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] Could not enumerate NeoForge mod JARs for VFS indexing: {}", t.getMessage());
		}
		return jars;
	}

	public static void startLayer2PreloadAsync() {
		AtlasCacheService atlas = atlasCacheService;
		if (atlas != null && LAYER_STATE.isEnabled(LayerId.LAYER_2_ATLAS)) {
			atlas.startPreloadAsync();
		}
	}

	public static void triggerDeferredDfuIfNeeded() {
		DEFERRED_DFU.triggerDeferredOptimizationAsync(rawTypes -> {
			Set<DSL.TypeReference> typed = new LinkedHashSet<>(rawTypes.size());
			for (Object obj : rawTypes) {
				if (obj instanceof DSL.TypeReference ref) {
					typed.add(ref);
				}
			}
			if (!typed.isEmpty()) {
				DataFixers.optimize(typed);
			}
		}, LOGGER);
	}

	public static void onResourceReloadStarting() {
		PROFILER.endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		PROFILER.endPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
		PROFILER.endPhaseOnce(StartupPhase.MOD_INIT);
		PROFILER.endPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
		PROFILER.endPhaseOnce(StartupPhase.CLIENT_SETUP);
		boolean subsequentReload = !RELOAD_SEEN.compareAndSet(false, true);
		if (subsequentReload) {
			VfsService service = vfsService;
			if (service != null) {
				service.refreshArchiveStates();
			}
		} else {
			PROFILER.beginPhaseOnce(StartupPhase.RESOURCE_DISCOVERY);
			PROFILER.beginPhaseOnce(StartupPhase.RESOURCE_RELOAD);
		}
	}

	public static void onResourceDiscoveryFinished() {
		PROFILER.endPhaseOnce(StartupPhase.RESOURCE_DISCOVERY);
	}

	public static void onResourceReloadFinished() {
		PROFILER.endPhaseOnce(StartupPhase.RESOURCE_RELOAD);
	}

	public static void onBootReady(String readyPoint) {
		if (!BOOT_COMPLETED.compareAndSet(false, true)) {
			return;
		}
		PROFILER.endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		PROFILER.endPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
		PROFILER.endPhaseOnce(StartupPhase.MOD_INIT);
		PROFILER.endPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
		PROFILER.endPhaseOnce(StartupPhase.CLIENT_SETUP);
		PROFILER.endPhaseOnce(StartupPhase.TOTAL_BOOT);
		double jvmWallMs = ManagementFactory.getRuntimeMXBean().getUptime();
		PROFILER.recordDurationMillis(StartupPhase.TOTAL_JVM_WALL, jvmWallMs);

		triggerDeferredDfuIfNeeded();

		NeoForgeClassPreloader preloader = classPreloader;
		if (preloader != null) {
			preloader.stop();
		}
		AtlasCacheService atlasToClear = atlasCacheService;
		if (atlasToClear != null) {
			atlasToClear.clearPreloaded();
		}

		CrashWatchdog wd = crashWatchdog;
		if (wd != null) {
			wd.markBootSucceeded();
		}

		StringBuilder extra = new StringBuilder(256);
		VfsService vfs = vfsService;
		extra.append(vfs != null ? vfs.formatStats() : "Layer 1 VFS Stats      : inactive");
		AtlasCacheService atlas = atlasCacheService;
		if (atlas != null) {
			extra.append("\n  ").append(atlas.formatStats(DEFERRED_DFU));
		}
		ModelBinaryCache models = modelBinaryCache;
		if (models != null) {
			extra.append("\n  ").append(models.formatStats());
		}
		extra.append("\n  ").append(LazyBlockStateStats.formatStats());
		NeoForgeClassPreloader cp = classPreloader;
		extra.append("\n  ").append(cp != null ? cp.formatStats() : "Layer 3 Class Preload  : inactive");
		extra.append("\n  Layer 5 Bytecode       : disabled (FML ClassProcessor pipeline)");

		String banner = null;
		ArenaCacheManager manager = cacheManager;
		if (manager != null) {
			double totalBootMs = PROFILER.getDurationMillis(StartupPhase.TOTAL_BOOT);
			BootHistory.RecordResult history = BootHistory.recordAndSave(
				manager.resolve(ArenaCacheManager.BOOT_HISTORY_FILE),
				totalBootMs,
				jvmWallMs
			);
			banner = history.formatBanner();
		}

		LOGGER.info("[WarpThread] Ready at {}. Boot watchdog cleared.", readyPoint);
		PROFILER.logSummary(LOGGER, banner, extra.toString());
	}

	public static void shutdown() {
		if (!SHUTDOWN_STARTED.compareAndSet(false, true)) {
			return;
		}
		closeResourcesQuietly();
	}

	private static void closeVfsQuietly() {
		VfsService service = vfsService;
		vfsService = null;
		if (service != null) {
			try {
				service.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing VfsService: {}", t.getMessage());
			}
		}
	}

	private static void closeResourcesQuietly() {
		NeoForgeClassPreloader preloader = classPreloader;
		classPreloader = null;
		if (preloader != null) {
			preloader.stop();
		}

		AtlasCacheService atlas = atlasCacheService;
		atlasCacheService = null;
		if (atlas != null) {
			try {
				atlas.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing AtlasCacheService: {}", t.getMessage());
			}
		}

		ModelBinaryCache models = modelBinaryCache;
		modelBinaryCache = null;
		if (models != null) {
			try {
				models.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing ModelBinaryCache: {}", t.getMessage());
			}
		}

		closeVfsQuietly();

		ArenaCacheManager manager = cacheManager;
		if (manager != null) {
			try {
				manager.closeAll();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing ArenaCacheManager: {}", t.getMessage());
			}
		}
	}
}
