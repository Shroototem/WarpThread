package shroototem.warpthread;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer3.ClassPrefetchService;
import shroototem.warpthread.layer4.ShapeUnions;
import shroototem.warpthread.layer4.StateValueRows;
import shroototem.warpthread.layer5.KnotTransformerBridge;
import shroototem.warpthread.layer5.MixinConfigHasher;
import shroototem.warpthread.layer5.PostMixinBytecodeCache;

/**
 * What the shared code needs from Fabric, and what only happens on Fabric. Every loader has a class with this name
 * and the methods that are not private here.
 */
public final class LoaderHooks {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);

	private static volatile ClassPrefetchService classPrefetchService;
	private static volatile PostMixinBytecodeCache bytecodeCache;

	private LoaderHooks() {
	}

	public static boolean isDedicatedServer() {
		return FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER;
	}

	static long preBootUptimeMs() {
		return ManagementFactory.getRuntimeMXBean().getUptime();
	}

	static Path gameDir() {
		return FabricLoader.getInstance().getGameDir();
	}

	static Path modsDir() {
		return gameDir().resolve("mods");
	}

	static FingerprintInputs fingerprintInputs(Path modsDir, Path resourcePacksDir) {
		FabricLoader loader = FabricLoader.getInstance();
		String loaderVersion = loader.getModContainer("fabricloader")
			.map(ModContainer::getMetadata)
			.map(meta -> meta.getVersion().getFriendlyString())
			.orElse("unknown");
		return new FingerprintInputs(
			loader.getRawGameVersion(),
			loaderVersion,
			Runtime.version().toString(),
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			modsDir,
			resourcePacksDir,
			loader.getConfigDir().toAbsolutePath().normalize(),
			detectMixinPluginModIds()
		);
	}

	private static Set<String> detectMixinPluginModIds() {
		Set<String> modIds = new LinkedHashSet<>();
		try {
			Class<?> iMixinConfigClass = Class.forName("org.spongepowered.asm.mixin.extensibility.IMixinConfig");
			var getPluginMethod = iMixinConfigClass.getMethod("getPlugin");
			var getCleanSourceIdMethod = iMixinConfigClass.getMethod("getCleanSourceId");
			List<?> activeConfigs = MixinConfigHasher.collectActiveConfigs();
			for (Object mixinConfig : activeConfigs) {
				if (mixinConfig == null) {
					continue;
				}
				Object plugin = getPluginMethod.invoke(mixinConfig);
				if (plugin != null) {
					Object sourceId = getCleanSourceIdMethod.invoke(mixinConfig);
					if (sourceId instanceof String id && !id.isBlank()) {
						modIds.add(id);
					}
				}
			}
		} catch (Throwable ignored) {
			// Mixin subsystem may be absent in unit tests or unusual launch environments.
		}
		return modIds;
	}

	/** Files outside the mods folder whose contents the file index should know as well. */
	static List<Path> extraArchives() {
		List<Path> paths = new ArrayList<>();
		FabricLoader.getInstance().getModContainer("minecraft")
			.ifPresent(container -> paths.addAll(container.getOrigin().getPaths()));
		return paths;
	}

	static void beforeIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
	}

	static void afterIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		LayerState layers = WarpThreadRuntime.layerState();

		// Layer 3: Background Class Prefetching.
		ClassPrefetchService prefetch = null;
		if (layers.isEnabled(LayerId.LAYER_3_PREFETCH)) {
			prefetch = ClassPrefetchService.initialize(manager, fingerprint, layers, LOGGER);
			classPrefetchService = prefetch;
		}

		// Analyze active Mixin configs once when Layer 3 or Layer 5 is enabled.
		MixinConfigHasher.MixinAnalysis mixinAnalysis = null;
		if (prefetch != null || layers.isEnabled(LayerId.LAYER_5_BYTECODE)) {
			mixinAnalysis = MixinConfigHasher.analyzeRuntime(fingerprint);
		}

		// Layer 5: Post-Mixin Bytecode Cache.
		PostMixinBytecodeCache bcCache = null;
		if (layers.isEnabled(LayerId.LAYER_5_BYTECODE) && mixinAnalysis != null) {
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
			ClassLoader targetCl = LoaderHooks.class.getClassLoader();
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
				layers,
				prefetch,
				bcCache,
				onLaunchStart,
				fastPathSafe,
				allTargets,
				mixinPkgs,
				LOGGER
			);
		}
	}

	static void onBootReady() {
		ClassPrefetchService prefetch = classPrefetchService;
		if (prefetch != null) {
			prefetch.onBootReady();
		}
		PostMixinBytecodeCache bcCache = bytecodeCache;
		if (bcCache != null) {
			bcCache.flushAsync();
		}
		LOGGER.info("[WarpThread] Merged {} shapes at once and used {} of {} state tables again.",
			ShapeUnions.merged(), StateValueRows.reused(), StateValueRows.tables());
		StateValueRows.close();
	}

	static void appendStats(StringBuilder stats) {
		ClassPrefetchService prefetch = classPrefetchService;
		if (prefetch != null) {
			stats.append("\n  ").append(prefetch.formatStats());
		}
		PostMixinBytecodeCache bcCache = bytecodeCache;
		if (bcCache != null) {
			stats.append("\n  ").append(bcCache.formatStats());
		}
	}

	static void close() {
		ClassPrefetchService prefetch = classPrefetchService;
		classPrefetchService = null;
		if (prefetch != null) {
			try {
				prefetch.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing ClassPrefetchService: {}", t.getMessage());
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
	}
}
