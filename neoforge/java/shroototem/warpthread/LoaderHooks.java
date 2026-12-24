package shroototem.warpthread;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.VersionInfo;
import net.neoforged.neoforgespi.language.IModInfo;
//? if >=1.21.9
import net.neoforged.neoforgespi.locating.IModFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer2.LazyBlockStateStats;
import shroototem.warpthread.layer3.ClassPreloader;
import shroototem.warpthread.layer3.GameClassWarmup;

/**
 * What the shared code needs from NeoForge, and what only happens on NeoForge. Every loader has a class with this
 * name and the package-private methods here.
 */
public final class LoaderHooks {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);

	private static volatile ClassPreloader classPreloader;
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
			IModInfo mod = mods.get(i).getModInfo();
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
		// NeoForge changes classes in its own way, which leaves no room for a cache of finished classes.
		WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "FML ClassProcessor pipeline");
		GameClassWarmup.start(LOGGER);
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_3_PREFETCH)) {
			ClassPreloader preloader = new ClassPreloader(manager, fingerprint, LOGGER);
			classPreloader = preloader;
			preloader.startAsync();
		}
	}

	static void afterIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		LOGGER.info("[WarpThread] NeoForge early init complete (Layers 0/1/2/3/4 active; Layer 5 skipped on FML pipeline).");
	}

	static void onBootReady() {
		ClassPreloader preloader = classPreloader;
		if (preloader != null) {
			preloader.onBootReady();
		}
	}

	static void appendStats(StringBuilder stats) {
		stats.append("\n  ").append(LazyBlockStateStats.formatStats());
		ClassPreloader preloader = classPreloader;
		stats.append("\n  ").append(preloader != null ? preloader.formatStats() : "Layer 3 Class Preload  : inactive");
		stats.append("\n  Layer 5 Bytecode       : disabled (FML ClassProcessor pipeline)");
	}

	static void close() {
		ClassPreloader preloader = classPreloader;
		classPreloader = null;
		if (preloader != null) {
			preloader.stop();
		}
	}
}
