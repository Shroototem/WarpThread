package shroototem.warpthread;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.Stream;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.VersionInfo;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforgespi.language.IModInfo;
//? if >=1.21.9
import net.neoforged.neoforgespi.locating.IModFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.FastBusLockHelper;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerId;
//? if >=1.21.9
import shroototem.warpthread.layer0.LoaderTransformCache;
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer2.LazyBlockStateStats;
import shroototem.warpthread.layer3.ClassPreloader;
import shroototem.warpthread.layer3.GameClassWarmup;
//? if >=1.21.9 {
import shroototem.warpthread.layer5.MixinConfigHasher;
import shroototem.warpthread.layer5.PostMixinBytecodeCache;
//?}

/**
 * What the shared code needs from NeoForge, and what only happens on NeoForge. Every loader has a class with this
 * name and the package-private methods here.
 */
public final class LoaderHooks {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);

	private static volatile ClassPreloader classPreloader;
	//? if >=1.21.9
	private static volatile PostMixinBytecodeCache bytecodeCache;
	private static volatile long preBootUptimeMs = -1L;

	private LoaderHooks() {
	}

	public static boolean isDedicatedServer() {
		//? if >=1.21.9 {
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		return loader != null && loader.getDist() == Dist.DEDICATED_SERVER;
		//?} else
		//return FMLLoader.getDist() == Dist.DEDICATED_SERVER;
	}

	public static void recordPreBootUptime() {
		if (preBootUptimeMs < 0L) {
			preBootUptimeMs = ManagementFactory.getRuntimeMXBean().getUptime();
		}
	}

	/** Has the mods built in a better order. Null if that is not wanted or not possible. */
	public static ModBuildOrder createModBuildOrder(Executor workers) {
		ArenaCacheManager manager = WarpThreadRuntime.cacheManager();
		return manager == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)
			? null
			: ModBuildOrder.create(manager.resolve(ModBuildOrder.FILE), workers, LoaderHooks::mods);
	}

	private static ModBuildOrder.Mods mods() {
		FastBusLockHelper.optimizeEventBus(NeoForge.EVENT_BUS);
		List<ModContainer> mods = ModList.get().getSortedMods();
		//? if >=1.21.9 {
		LoadingModList loading = FMLLoader.getCurrent().getLoadingModList();
		//?} else
		//LoadingModList loading = LoadingModList.get();
		Map<IModInfo, Integer> positions = new IdentityHashMap<>();
		List<String> ids = new ArrayList<>(mods.size());
		int[][] predecessors = new int[mods.size()][];
		int[] classes = new int[mods.size()];
		for (int i = 0; i < classes.length; i++) {
			ModContainer container = mods.get(i);
			FastBusLockHelper.optimizeEventBus(container.getEventBus());
			IModInfo mod = container.getModInfo();
			positions.put(mod, i);
			ids.add(mod.getModId());
			predecessors[i] = loading.getDependencies(mod).stream().mapToInt(positions::get).distinct().toArray();
			classes[i] = mod.getOwningFile().getFile().getScanResult().getClasses().size();
		}
		return new ModBuildOrder.Mods(ids, predecessors, classes);
	}

	static long preBootUptimeMs() {
		return preBootUptimeMs >= 0L ? preBootUptimeMs : ManagementFactory.getRuntimeMXBean().getUptime();
	}

	static Path gameDir() {
		return FMLPaths.GAMEDIR.get();
	}

	static Path modsDir() {
		return FMLPaths.MODSDIR.get();
	}

	/** Only the mods and the versions count here, not the resource packs or the configs. */
	static FingerprintInputs fingerprintInputs(Path modsDir, Path resourcePacksDir) {
		String mcVersion = "unknown";
		String loaderVersion = "neoforge-unknown";
		//? if >=1.21.9 {
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		VersionInfo info = loader != null ? loader.getVersionInfo() : null;
		//?} else
		//VersionInfo info = FMLLoader.versionInfo();
		if (info != null) {
			mcVersion = info.mcVersion();
			loaderVersion = "neoforge-" + info.neoForgeVersion();
		}
		return new FingerprintInputs(
			mcVersion,
			loaderVersion,
			Runtime.version().toString(),
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			modsDir,
			null,
			null,
			Set.of()
		);
	}

	/** Files outside the mods folder whose contents the file index should know as well. */
	static List<Path> extraArchives() {
		List<Path> paths = new ArrayList<>();
		//? if >=1.21.9 {
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		LoadingModList modList = loader != null ? loader.getLoadingModList() : null;
		if (modList != null) {
			for (IModFile modFile : modList.getAllModFiles()) {
				if (modFile != null) {
					paths.add(modFile.getFilePath());
				}
			}
		}
		//?} else {
		/*LoadingModList modList = LoadingModList.get();
		if (modList != null) {
			modList.getModFiles().forEach(modFile -> paths.add(modFile.getFile().getFilePath()));
		}
		*///?}
		return paths;
	}

	static void beforeIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		// On NeoForge, ClassPreloader already hides Mixin transformation off the critical path; enabling
		// Layer 5 added net overhead on both cold and warm starts in 444-mod benchmarks.
		WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "FML ClassProcessor pipeline");
		GameClassWarmup.start(LOGGER);
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_3_PREFETCH)) {
			ClassPreloader preloader = new ClassPreloader(manager, fingerprint, LOGGER);
			classPreloader = preloader;
			preloader.startAsync();
		}
	}

	//? if >=1.21.9 {
	private static void initBytecodeCache(ArenaCacheManager manager, ModpackFingerprint baseFingerprint) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_5_BYTECODE)) {
			return;
		}
		if (!LoaderTransformCache.hasBytecodeHook()) {
			WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "ClassTransformer hook unavailable");
			return;
		}
		try {
			ModpackFingerprint envFingerprint = computeFmlBytecodeSalt(baseFingerprint);
			MixinConfigHasher.MixinAnalysis analysis = MixinConfigHasher.analyzeRuntime(envFingerprint);
			PostMixinBytecodeCache cache = new PostMixinBytecodeCache(
				manager,
				analysis.combinedFingerprint(),
				analysis.excludedTargets(),
				analysis.mixinPackages(),
				LOGGER
			);
			boolean loaded = cache.tryLoad();
			if (LoaderTransformCache.activateBytecodeCache(cache)) {
				bytecodeCache = cache;
				LOGGER.info(
					"[WarpThread] Layer 5 Bytecode Cache ready (configs={}, targets={}, excludedTargets={}, cachedClasses={}).",
					analysis.configCount(),
					analysis.allTransformableTargets().size(),
					analysis.excludedTargets().size(),
					loaded ? cache.cachedCount() : 0
				);
			} else {
				cache.close();
				WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "ClassTransformer activation failed");
			}
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Disabling Layer 5 Bytecode Cache: {}", t.toString());
			WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, t.toString());
		}
	}

	/**
	 * Folds ordered ClassProcessor names and config file contents for mods with active Mixin plugins into the
	 * Layer 5 fingerprint. Unrelated configs created/updated during boot (e.g. fml.toml) are ignored so Layer 5
	 * does not falsely invalidate between cold and warm starts.
	 */
	private static ModpackFingerprint computeFmlBytecodeSalt(ModpackFingerprint base) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			ByteBuffer bb = ByteBuffer.allocate(16);
			bb.putLong(base.high());
			bb.putLong(base.low());
			md.update(bb.array());
			md.update("WARPTHREAD_FML_L5_V2".getBytes(StandardCharsets.UTF_8));
			for (String proc : LoaderTransformCache.processorNames()) {
				md.update(proc.getBytes(StandardCharsets.UTF_8));
				md.update((byte) 0);
			}
			Set<String> pluginModIds = detectMixinPluginModIds();
			Path configDir = FMLPaths.CONFIGDIR.get().toAbsolutePath().normalize();
			if (!pluginModIds.isEmpty() && Files.isDirectory(configDir)) {
				List<String> sortedIds = new ArrayList<>(pluginModIds);
				sortedIds.sort(String::compareTo);
				List<Path> matched = new ArrayList<>();
				try (Stream<Path> direct = Files.list(configDir)) {
					direct.filter(Files::isRegularFile).forEach(file -> {
						Path namePath = file.getFileName();
						if (namePath == null) {
							return;
						}
						String lowerName = namePath.toString().toLowerCase(Locale.ROOT);
						for (String modId : sortedIds) {
							if (lowerName.equals(modId)
								|| lowerName.startsWith(modId + ".")
								|| lowerName.startsWith(modId + "-")
								|| lowerName.startsWith(modId + "_")) {
								matched.add(file);
								break;
							}
						}
					});
				}
				matched.sort(Comparator.comparing(p -> p.getFileName().toString()));
				for (Path file : matched) {
					try {
						BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
						md.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
						md.update((byte) 0);
						if (attrs.size() <= 4L * 1024L * 1024L) {
							md.update(Files.readAllBytes(file));
							md.update((byte) 0);
						}
					} catch (IOException ignored) {
						// Ignore transient unreadable config files.
					}
				}
			}
			byte[] hash = md.digest();
			ByteBuffer out = ByteBuffer.wrap(hash);
			return new ModpackFingerprint(out.getLong(), out.getLong());
		} catch (NoSuchAlgorithmException | IOException e) {
			return base;
		}
	}

	private static Set<String> detectMixinPluginModIds() {
		Set<String> modIds = new LinkedHashSet<>();
		try {
			Class<?> iMixinConfigClass = Class.forName("org.spongepowered.asm.mixin.extensibility.IMixinConfig");
			var getPluginMethod = iMixinConfigClass.getMethod("getPlugin");
			var getCleanSourceIdMethod = iMixinConfigClass.getMethod("getCleanSourceId");
			for (Object cfg : MixinConfigHasher.collectActiveConfigs()) {
				if (cfg == null) {
					continue;
				}
				if (getPluginMethod.invoke(cfg) != null) {
					Object sourceId = getCleanSourceIdMethod.invoke(cfg);
					if (sourceId instanceof String id && !id.isBlank()) {
						modIds.add(id.toLowerCase(Locale.ROOT));
					}
				}
			}
		} catch (Throwable ignored) {
		}
		return modIds;
	}
	//?}

	static void afterIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		//? if >=1.21.9 {
		LOGGER.info("[WarpThread] NeoForge early init complete (Layers 0/1/2/3/4 active; Layer 5 {}).",
			bytecodeCache != null ? "active" : "inactive");
		//?} else {
		/*LOGGER.info("[WarpThread] NeoForge early init complete (Layers 0/1/2/3/4 active; Layer 5 skipped on FML pipeline).");
		*///?}
	}

	static void onBootReady() {
		ClassPreloader preloader = classPreloader;
		if (preloader != null) {
			preloader.onBootReady();
		}
		//? if >=1.21.9 {
		PostMixinBytecodeCache bcCache = bytecodeCache;
		if (bcCache != null) {
			bcCache.flushAsync();
		}
		//?}
	}

	static void appendStats(StringBuilder stats) {
		stats.append("\n  ").append(LazyBlockStateStats.formatStats());
		ClassPreloader preloader = classPreloader;
		stats.append("\n  ").append(preloader != null ? preloader.formatStats() : "Layer 3 Class Preload  : inactive");
		//? if >=1.21.9 {
		PostMixinBytecodeCache bcCache = bytecodeCache;
		stats.append("\n  ").append(bcCache != null ? bcCache.formatStats() : "Layer 5 Bytecode       : inactive");
		//?} else {
		/*stats.append("\n  Layer 5 Bytecode       : disabled (FML pipeline)");
		*///?}
	}

	static void close() {
		ClassPreloader preloader = classPreloader;
		classPreloader = null;
		if (preloader != null) {
			preloader.stop();
		}
		//? if >=1.21.9 {
		LoaderTransformCache.deactivateBytecodeCache();
		PostMixinBytecodeCache bcCache = bytecodeCache;
		bytecodeCache = null;
		if (bcCache != null) {
			try {
				bcCache.close();
			} catch (Throwable t) {
				LOGGER.warn("[WarpThread] Error closing PostMixinBytecodeCache: {}", t.getMessage());
			}
		}
		//?}
	}
}
