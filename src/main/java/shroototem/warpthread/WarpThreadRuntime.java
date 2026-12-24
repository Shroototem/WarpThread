package shroototem.warpthread;

import com.mojang.datafixers.DSL;
import java.io.IOException;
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
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.util.datafix.DataFixers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BackgroundResource;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.BootHistory;
import shroototem.warpthread.layer0.ClassMemoryHeadroom;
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
import shroototem.warpthread.layer3.ClassPrefetchService;
import shroototem.warpthread.layer4.MixinNeighbours;
import shroototem.warpthread.layer4.ModelBinaryCache;
import shroototem.warpthread.layer4.ShapeUnions;
import shroototem.warpthread.layer4.StateValueRows;
import shroototem.warpthread.layer5.KnotTransformerBridge;
import shroototem.warpthread.layer5.MixinConfigHasher;
import shroototem.warpthread.layer5.PostMixinBytecodeCache;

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
	private static final int MIN_CPUS_FOR_BACKGROUND_INDEX = 4;
	private static final long INDEX_CLOSE_WAIT_MS = 5000L;
	private static final BackgroundResource<VfsService> VFS = new BackgroundResource<>();

	private static volatile ArenaCacheManager cacheManager;
	private static volatile ModpackFingerprint currentFingerprint;
	private static volatile AtlasCacheService atlasCacheService;
	private static volatile ClassPrefetchService classPrefetchService;
	private static volatile ModelBinaryCache modelBinaryCache;
	private static volatile PostMixinBytecodeCache bytecodeCache;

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

	/** The file index, or {@code null} while it is still being made. Until then the game reads its packs itself. */
	public static VfsService vfsService() {
		return VFS.get();
	}

	/** Waits for the file index if it is still being made. Gives {@code null} if there is none. */
	public static VfsService awaitVfsService() {
		return VFS.await();
	}

	public static AtlasCacheService atlasCacheService() {
		return atlasCacheService;
	}

	public static ClassPrefetchService classPrefetchService() {
		return classPrefetchService;
	}

	/**
	 * Whether block models may be made on demand. That replaces how the game bakes and hands out models, so it
	 * is left alone as soon as another mod has changed the same code.
	 */
	public static synchronized boolean mayBakeModelsOnDemand(Class<?>... modelClasses) {
		if (!LAYER_STATE.isEnabled(LayerId.LAYER_4_MODELS)) {
			return false;
		}
		if (modelBinaryCache != null) {
			return true;
		}
		Set<String> others = MixinNeighbours.changing(modelClasses);
		ArenaCacheManager manager = cacheManager;
		ModpackFingerprint fingerprint = currentFingerprint;
		if (!others.isEmpty() || manager == null || fingerprint == null) {
			LAYER_STATE.disable(LayerId.LAYER_4_MODELS, "model loading is changed by " + others);
			LOGGER.info("[WarpThread] Baking all models up front, because other mods change model loading too: {}", others);
			return false;
		}
		ModelBinaryCache modelCache = new ModelBinaryCache(manager, fingerprint, LOGGER);
		boolean loaded = modelCache.tryLoad();
		modelBinaryCache = modelCache;
		LOGGER.info("[WarpThread] Baking plain block models on demand (saved models: {}).", loaded ? modelCache.cachedCount() : 0);
		return true;
	}

	public static ModelBinaryCache modelBinaryCache() {
		return modelBinaryCache;
	}

	public static PostMixinBytecodeCache bytecodeCache() {
		return bytecodeCache;
	}

	public static ModpackFingerprint currentFingerprint() {
		return currentFingerprint;
	}

	public static boolean isBootCompleted() {
		return BOOT_COMPLETED.get();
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
		PROFILER.recordDurationMillis(StartupPhase.JVM_PRE_BOOT, ManagementFactory.getRuntimeMXBean().getUptime());
		PROFILER.beginPhaseOnce(StartupPhase.TOTAL_BOOT);
		PROFILER.beginPhaseOnce(StartupPhase.PRE_LAUNCH);

		try {
			FabricLoader loader = FabricLoader.getInstance();
			Path gameDir = loader.getGameDir().toAbsolutePath().normalize();
			Path cacheDir = gameDir.resolve(".cache").resolve(WarpThread.MOD_ID);
			Path modsDir = gameDir.resolve("mods");
			Path resourcePacksDir = gameDir.resolve("resourcepacks");
			Path configDir = loader.getConfigDir().toAbsolutePath().normalize();

			String mcVersion = loader.getRawGameVersion();
			String loaderVersion = loader.getModContainer("fabricloader")
				.map(ModContainer::getMetadata)
				.map(meta -> meta.getVersion().getFriendlyString())
				.orElse("unknown");
			String javaVersion = Runtime.version().toString();
			Set<String> mixinPluginModIds = ModpackFingerprinter.detectMixinPluginModIds();

			ArenaCacheManager manager = new ArenaCacheManager(cacheDir);
			cacheManager = manager;
			Runtime.getRuntime().addShutdownHook(new Thread(WarpThreadRuntime::shutdown, "WarpThread-Shutdown"));

			ModpackFingerprint fingerprint = ModpackFingerprinter.compute(new FingerprintInputs(
				mcVersion,
				loaderVersion,
				javaVersion,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				modsDir,
				resourcePacksDir,
				configDir,
				mixinPluginModIds
			));
			currentFingerprint = fingerprint;

			// Invalidate all stale data caches if the modpack fingerprint changed since last launch.
			Path fpFile = manager.resolve(ArenaCacheManager.FINGERPRINT_FILE);
			ModpackFingerprint stored = ModpackFingerprint.load(fpFile).orElse(null);
			boolean fingerprintMismatch = !fingerprint.equals(stored);
			if (fingerprintMismatch) {
				manager.invalidateAfterModChange();
				fingerprint.save(fpFile);
			}

			// Layer 1: Persistent VFS Index & Hot Assets Blob.
			if (LAYER_STATE.isEnabled(LayerId.LAYER_1_VFS)) {
				VFS.open(
					"WarpThread-Index",
					Runtime.getRuntime().availableProcessors() >= MIN_CPUS_FOR_BACKGROUND_INDEX,
					() -> openLayer1(manager, fingerprint, modsDir, resourcePacksDir, fingerprintMismatch)
				);
			} else {
				LOGGER.info("[WarpThread] Layer 1 VFS disabled: {}",
					LAYER_STATE.getDisableReason(LayerId.LAYER_1_VFS).orElse("disabled"));
			}

			// Layer 2: Pre-Stitched Atlas Cache & Startup Trims.
			if (LAYER_STATE.isEnabled(LayerId.LAYER_2_ATLAS)) {
				atlasCacheService = new AtlasCacheService(manager, fingerprint, LAYER_STATE, LOGGER);
			}

			// Layer 3: Background Class Prefetching.
			ClassPrefetchService prefetch = null;
			if (LAYER_STATE.isEnabled(LayerId.LAYER_3_PREFETCH)) {
				prefetch = ClassPrefetchService.initialize(manager, fingerprint, LAYER_STATE, LOGGER);
				classPrefetchService = prefetch;
			}

			// Analyze active Mixin configs once when Layer 3 or Layer 5 is enabled.
			MixinConfigHasher.MixinAnalysis mixinAnalysis = null;
			if (prefetch != null || LAYER_STATE.isEnabled(LayerId.LAYER_5_BYTECODE)) {
				mixinAnalysis = MixinConfigHasher.analyzeRuntime(fingerprint);
			}

			// Layer 5: Post-Mixin Bytecode Cache.
			PostMixinBytecodeCache bcCache = null;
			if (LAYER_STATE.isEnabled(LayerId.LAYER_5_BYTECODE) && mixinAnalysis != null) {
				bcCache = new PostMixinBytecodeCache(
					manager,
					mixinAnalysis.combinedFingerprint(),
					mixinAnalysis.excludedTargets(),
					mixinAnalysis.mixinPackages(),
					LOGGER
				);
				boolean loadedBc = bcCache.tryLoad();
				bytecodeCache = bcCache;
				LOGGER.info(
					"[WarpThread] Layer 5 Bytecode Cache ready (configs={}, targets={}, excludedTargets={}, excludedPkgs={}, cachedClasses={}, fastPath={}).",
					mixinAnalysis.configCount(),
					mixinAnalysis.allTransformableTargets().size(),
					mixinAnalysis.excludedTargets().size(),
					mixinAnalysis.mixinPackages().size(),
					loadedBc ? bcCache.cachedCount() : 0,
					mixinAnalysis.fastPathSafe()
				);
			}

			// Configure Layer 3 exclusions so prefetch threads only touch lock-free untouched classes
			// and Layer-5-cached Mixin targets — never contending on synchronized(MixinTransformer).
			if (prefetch != null && mixinAnalysis != null) {
				Set<String> prefetchExcludedPackages = new LinkedHashSet<>(mixinAnalysis.mixinPackages());
				prefetchExcludedPackages.addAll(mixinAnalysis.pluginPackages());
				Set<String> uncachedMixinTargets = new LinkedHashSet<>(mixinAnalysis.allTransformableTargets());
				if (bcCache != null) {
					uncachedMixinTargets.removeAll(bcCache.cachedClassNames());
				}
				prefetch.setExclusions(prefetchExcludedPackages, uncachedMixinTargets);
			}

			// Install shared Knot transformer hook once for Layers 3 & 5, deferred until Main loads
			// so other preLaunch entrypoints (e.g., MixinExtras) complete initialization first.
			if (prefetch != null || bcCache != null) {
				ClassLoader targetCl = WarpThreadRuntime.class.getClassLoader();
				ClassPrefetchService prefetchRef = prefetch;
				Runnable onLaunchStart = () -> {
					if (prefetchRef != null && prefetchRef.hasCachedOrder()) {
						prefetchRef.startPrefetch(targetCl);
						LOGGER.info("[WarpThread] Layer 3 Class Prefetch started ({} daemon workers).",
							prefetchRef.workerThreads());
					}
				};
				boolean fastPathSafe = mixinAnalysis != null && mixinAnalysis.fastPathSafe();
				Set<String> allTargets = mixinAnalysis != null ? mixinAnalysis.allTransformableTargets() : Set.of();
				Set<String> mixinPkgs = mixinAnalysis != null ? mixinAnalysis.mixinPackages() : Set.of();
				KnotTransformerBridge.install(
					targetCl,
					LAYER_STATE,
					prefetch,
					bcCache,
					onLaunchStart,
					fastPathSafe,
					allTargets,
					mixinPkgs,
					LOGGER
				);
			}
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Unexpected error during preLaunch; falling back to vanilla startup.", t);
			LAYER_STATE.disableAllOptimizations("preLaunch failure: " + t.getMessage());
			closeResourcesQuietly();
		} finally {
			PROFILER.endPhaseOnce(StartupPhase.PRE_LAUNCH);
			PROFILER.beginPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		}
	}

	private static VfsService openLayer1(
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
					VfsService service = VfsService.openFromCache(manager, fingerprint, LAYER_STATE, LOGGER);
					LOGGER.info("[WarpThread] Layer 1 VFS loaded from cache (fingerprint={}, archives={}, entries={}).",
						fingerprint.toHex(), service.index().archiveCount(), service.index().entryCount());
					return service;
				} catch (Throwable t) {
					LOGGER.warn("[WarpThread] Cached VFS index invalid ({}); rebuilding.", t.getMessage());
				}
			}

			long vfsStartNanos = System.nanoTime();
			manager.invalidateLayerCaches(LayerId.LAYER_1_VFS);
			List<Path> extraArchives = collectVanillaMinecraftJars();
			VfsIndexBuilder.BuildResult result = VfsIndexBuilder.build(
				manager, fingerprint, modsDir, resourcePacksDir, extraArchives, LOGGER
			);
			VfsService service = VfsService.openFromCache(manager, fingerprint, LAYER_STATE, LOGGER);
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
			return service;
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Failed to initialize Layer 1 VFS; falling back to vanilla pack access.", t);
			LAYER_STATE.disable(LayerId.LAYER_1_VFS, "Layer 1 init failed: " + t.getMessage());
			return null;
		}
	}

	private static List<Path> collectVanillaMinecraftJars() {
		List<Path> jars = new ArrayList<>();
		try {
			FabricLoader.getInstance().getModContainer("minecraft").ifPresent(container -> {
				for (Path path : container.getOrigin().getPaths()) {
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
			});
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] Could not locate vanilla Minecraft JAR for VFS indexing: {}", t.getMessage());
		}
		return jars;
	}

	public static void onMainInitStarted() {
		KnotTransformerBridge.notifyGameLaunchStarted();
	}

	public static void startLayer2PreloadAsync() {
		ArenaCacheManager manager = cacheManager;
		if (manager != null) {
			VFS.whenReady(vfs -> vfs.prepareListings(manager.resolve(ArenaCacheManager.LISTINGS_FILE)));
		}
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
			VfsService service = vfsService();
			if (service != null) {
				service.refreshArchiveStates();
			}
		} else {
			awaitVfsService();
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

	/**
	 * The game has loaded and shows its first screen. That need not be the title screen: it can be a notice, a
	 * world, or a mod's own menu, and the start is over then as well.
	 */
	public static void onGameLoaded(boolean titleScreenNext) {
		if (!titleScreenNext) {
			onBootReady("Client First Screen");
		}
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

		ClassMemoryHeadroom.stop();

		ClassPrefetchService prefetch = classPrefetchService;
		if (prefetch != null) {
			prefetch.onBootReady();
		}

		PostMixinBytecodeCache bcCache = bytecodeCache;
		if (bcCache != null) {
			bcCache.flushAsync();
		}

		triggerDeferredDfuIfNeeded();
		finishListings();
		AtlasCacheService atlasToClear = atlasCacheService;
		if (atlasToClear != null) {
			atlasToClear.clearPreloaded();
		}

		LOGGER.info("[WarpThread] Merged {} shapes at once and used {} of {} state tables again.",
			ShapeUnions.merged(), StateValueRows.reused(), StateValueRows.tables());
		StateValueRows.close();

		StringBuilder extra = new StringBuilder(256);
		VfsService vfs = vfsService();
		extra.append(vfs != null ? vfs.formatStats() : "Layer 1 VFS Stats      : inactive");
		AtlasCacheService atlas = atlasCacheService;
		if (atlas != null) {
			extra.append("\n  ").append(atlas.formatStats(DEFERRED_DFU));
		}
		if (prefetch != null) {
			extra.append("\n  ").append(prefetch.formatStats());
		}
		ModelBinaryCache models = modelBinaryCache;
		if (models != null) {
			extra.append("\n  ").append(models.formatStats());
		}
		if (bcCache != null) {
			extra.append("\n  ").append(bcCache.formatStats());
		}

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

		LOGGER.info("[WarpThread] Ready at {}.", readyPoint);
		PROFILER.logSummary(LOGGER, banner, extra.toString());
	}

	private static void finishListings() {
		VfsService vfs = vfsService();
		ArenaCacheManager manager = cacheManager;
		if (vfs == null || manager == null) {
			return;
		}
		Thread writer = new Thread(() -> {
			try {
				vfs.finishListings(manager.resolve(ArenaCacheManager.LISTINGS_FILE));
			} catch (IOException e) {
				LOGGER.warn("[WarpThread] Could not save the list of resource listings: {}", e.toString());
			}
		}, "WarpThread-ListingsWriter");
		writer.setDaemon(true);
		writer.start();
	}

	public static void shutdown() {
		if (!SHUTDOWN_STARTED.compareAndSet(false, true)) {
			return;
		}
		closeResourcesQuietly();
	}

	private static void closeResourcesQuietly() {
		ClassPrefetchService prefetch = classPrefetchService;
		classPrefetchService = null;
		if (prefetch != null) {
			try {
				prefetch.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing ClassPrefetchService: {}", t.getMessage());
			}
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

		PostMixinBytecodeCache bcCache = bytecodeCache;
		bytecodeCache = null;
		if (bcCache != null) {
			try {
				bcCache.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing PostMixinBytecodeCache: {}", t.getMessage());
			}
		}

		VFS.close(INDEX_CLOSE_WAIT_MS);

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
