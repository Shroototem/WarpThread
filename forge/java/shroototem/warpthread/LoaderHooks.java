package shroototem.warpthread;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executor;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerId;
//? if >=1.21.3
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer3.ClassPreloader;
import shroototem.warpthread.layer3.GameClassWarmup;

/**
 * What the shared code needs from Forge. Every loader has a class with this name and the package-private methods
 * here.
 */
public final class LoaderHooks {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);

	private static volatile ClassPreloader classPreloader;
	private static volatile long preBootUptimeMs = -1L;

	private LoaderHooks() {
	}

	public static boolean isDedicatedServer() {
		return FMLLoader.getDist() == Dist.DEDICATED_SERVER;
	}

	public static void recordPreBootUptime() {
		if (preBootUptimeMs < 0L) {
			preBootUptimeMs = ManagementFactory.getRuntimeMXBean().getUptime();
		}
	}

	//? if >=1.21.3 {
	/** Has the mods built in a better order. Null if that is not wanted or not possible. */
	public static ModBuildOrder createModBuildOrder(Executor workers) {
		ArenaCacheManager manager = WarpThreadRuntime.cacheManager();
		return manager == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)
			? null
			: ModBuildOrder.create(manager.resolve(ModBuildOrder.FILE), workers, LoaderHooks::mods);
	}

	/** Forge hands over a step of its own first, and then the mods with the dependencies it reads like this. */
	private static ModBuildOrder.Mods mods() {
		//? if >=26.1 {
		List<ModContainer> mods = ModList.getLoadedMods();
		//?} else
		//List<ModContainer> mods = ModList.get().getLoadedMods();
		int count = mods.size() + 1;
		Map<String, Integer> positions = new HashMap<>();
		List<String> ids = new ArrayList<>(count);
		List<Set<Integer>> waitsFor = new ArrayList<>(count);
		int[] classes = new int[count];
		ids.add("");
		waitsFor.add(Set.of());
		for (ModContainer mod : mods) {
			positions.put(mod.getModId(), ids.size());
			classes[ids.size()] = mod.getModInfo().getOwningFile().getFile().getScanResult().getClasses().size();
			ids.add(mod.getModId());
			waitsFor.add(new TreeSet<>());
		}
		for (int i = 1; i < count; i++) {
			for (IModInfo.ModVersion dependency : mods.get(i - 1).getModInfo().getDependencies()) {
				Integer other = positions.get(dependency.getModId());
				if (other != null && dependency.getOrdering() == IModInfo.Ordering.AFTER) {
					waitsFor.get(i).add(other);
				} else if (other != null && dependency.getOrdering() == IModInfo.Ordering.BEFORE) {
					waitsFor.get(other).add(i);
				}
			}
		}
		int[][] predecessors = new int[count][];
		for (int i = 0; i < count; i++) {
			predecessors[i] = waitsFor.get(i).stream().mapToInt(Integer::intValue).toArray();
		}
		return new ModBuildOrder.Mods(ids, predecessors, classes);
	}	//?}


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
		return new FingerprintInputs(
			FMLLoader.versionInfo().mcVersion(),
			"forge-" + FMLLoader.versionInfo().forgeVersion(),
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
		//? if >=26.1 {
		for (ModFileInfo mod : LoadingModList.getModFiles()) {
		//?} else {
		/*for (ModFileInfo mod : LoadingModList.get().getModFiles()) {
		*///?}
			paths.add(mod.getFile().getFilePath());
		}
		return paths;
	}

	static void beforeIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		// Forge changes classes in its own way, which leaves no room for a cache of finished classes.
		WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "Forge class pipeline");
		GameClassWarmup.start(LOGGER);
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_3_PREFETCH)) {
			ClassPreloader preloader = new ClassPreloader(manager, fingerprint, LOGGER);
			classPreloader = preloader;
			preloader.startAsync();
		}
	}

	static void afterIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		LOGGER.info("[WarpThread] Forge early init complete.");
	}

	static void onBootReady() {
		ClassPreloader preloader = classPreloader;
		if (preloader != null) {
			preloader.onBootReady();
		}
	}

	static void appendStats(StringBuilder stats) {
		ClassPreloader preloader = classPreloader;
		stats.append("\n  ").append(preloader != null ? preloader.formatStats() : "Layer 3 Class Preload  : inactive");
	}

	static void close() {
		ClassPreloader preloader = classPreloader;
		classPreloader = null;
		if (preloader != null) {
			preloader.stop();
		}
	}
}
