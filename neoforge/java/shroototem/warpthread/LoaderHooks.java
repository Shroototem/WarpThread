package shroototem.warpthread;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.VersionInfo;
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
import shroototem.warpthread.layer3.NeoForgeClassPreloader;

/**
 * What the shared code needs from NeoForge, and what only happens on NeoForge. Every loader has a class with this
 * name and the package-private methods here.
 */
public final class LoaderHooks {
	private static final Logger LOGGER = LoggerFactory.getLogger(WarpThread.MOD_ID);
	private static final int MIN_CPUS_FOR_WARMUP = 4;

	private static volatile NeoForgeClassPreloader classPreloader;
	private static volatile long preBootUptimeMs = -1L;

	private LoaderHooks() {
	}

	public static boolean isDedicatedServer() {
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		return loader != null && loader.getDist() == Dist.DEDICATED_SERVER;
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
			: ModBuildOrder.create(manager.resolve(ModBuildOrder.FILE), workers);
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
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		VersionInfo info = loader != null ? loader.getVersionInfo() : null;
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
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		LoadingModList modList = loader != null ? loader.getLoadingModList() : null;
		if (modList != null) {
			for (IModFile modFile : modList.getAllModFiles()) {
				if (modFile != null) {
					paths.add(modFile.getFilePath());
				}
			}
		}
		return paths;
	}

	static void beforeIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		// NeoForge changes classes in its own way, which leaves no room for a cache of finished classes.
		WarpThreadRuntime.layerState().disable(LayerId.LAYER_5_BYTECODE, "FML ClassProcessor pipeline");
		warmGameClasses();
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_3_PREFETCH)) {
			NeoForgeClassPreloader preloader = new NeoForgeClassPreloader(manager, fingerprint, LOGGER);
			classPreloader = preloader;
			preloader.startAsync();
		}
	}

	static void afterIndex(ArenaCacheManager manager, ModpackFingerprint fingerprint) {
		LOGGER.info("[WarpThread] NeoForge early init complete (Layers 0/1/2/3/4 active; Layer 5 skipped on FML pipeline).");
	}

	/**
	 * Prepares the game's table of axis orders while the main thread is still busy with other things. It takes the
	 * first blocks a tenth of a second. Only classes that need no other part of the game may be prepared like this:
	 * two threads that prepare classes which need each other would wait for each other forever.
	 */
	private static void warmGameClasses() {
		if (Runtime.getRuntime().availableProcessors() < MIN_CPUS_FOR_WARMUP) {
			return;
		}
		ClassLoader loader = LoaderHooks.class.getClassLoader();
		try {
			// The only thing the table needs, and the game needs it right away too. So it is ready before both.
			Class.forName("net.minecraft.util.Util", true, loader);
		} catch (ClassNotFoundException | LinkageError e) {
			LOGGER.debug("[WarpThread] Could not prepare the axis orders", e);
			return;
		}
		Thread worker = new Thread(() -> {
			try {
				Class.forName("com.mojang.math.SymmetricGroup3", true, loader);
			} catch (ClassNotFoundException | LinkageError e) {
				LOGGER.debug("[WarpThread] Could not prepare the axis orders", e);
			}
		}, "WarpThread-GameClasses");
		worker.setDaemon(true);
		worker.setContextClassLoader(loader);
		worker.start();
	}

	static void onBootReady() {
		NeoForgeClassPreloader preloader = classPreloader;
		if (preloader != null) {
			preloader.onBootReady();
		}
	}

	static void appendStats(StringBuilder stats) {
		stats.append("\n  ").append(LazyBlockStateStats.formatStats());
		NeoForgeClassPreloader preloader = classPreloader;
		stats.append("\n  ").append(preloader != null ? preloader.formatStats() : "Layer 3 Class Preload  : inactive");
		stats.append("\n  Layer 5 Bytecode       : disabled (FML ClassProcessor pipeline)");
	}

	static void close() {
		NeoForgeClassPreloader preloader = classPreloader;
		classPreloader = null;
		if (preloader != null) {
			preloader.stop();
		}
	}
}
