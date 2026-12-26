package shroototem.warpthread.layer0;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import net.neoforged.fml.ModWorkManager;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.WarpThreadRuntime;

/**
 * Loads NeoForge mod configs in parallel across CPU cores, grouped by {@code modId} so each mod's own
 * configs still load and fire {@code ModConfigEvent.Loading} in exact registration order while independent
 * mods parse TOML files and run their config-load handlers concurrently.
 */
public final class ParallelConfigLoader {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_CPUS = 4;
	private static final int MIN_MODS = 4;

	private static final Field CONFIG_SETS_FIELD = resolveConfigSetsField();
	private static final Method OPEN_CONFIG_METHOD = resolveOpenConfigMethod();

	private ParallelConfigLoader() {
	}

	private static Field resolveConfigSetsField() {
		try {
			Field f = ConfigTracker.class.getDeclaredField("configSets");
			f.setAccessible(true);
			return f;
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] ConfigTracker.configSets unavailable", t);
			return null;
		}
	}

	private static Method resolveOpenConfigMethod() {
		try {
			Method m = ConfigTracker.class.getDeclaredMethod("openConfig", ModConfig.class, Path.class, Path.class);
			m.setAccessible(true);
			return m;
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] ConfigTracker.openConfig unavailable", t);
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	public static void loadConfigsParallel(ConfigTracker tracker, ModConfig.Type type, Path configBasePath) {
		if (tracker == null
			|| type == null
			|| CONFIG_SETS_FIELD == null
			|| OPEN_CONFIG_METHOD == null
			|| Runtime.getRuntime().availableProcessors() < MIN_CPUS
			|| !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)) {
			tracker.loadConfigs(type, configBasePath);
			return;
		}

		Set<ModConfig> configs;
		try {
			Map<ModConfig.Type, Set<ModConfig>> sets =
				(Map<ModConfig.Type, Set<ModConfig>>) CONFIG_SETS_FIELD.get(tracker);
			configs = sets == null ? null : sets.get(type);
		} catch (Throwable t) {
			tracker.loadConfigs(type, configBasePath);
			return;
		}

		if (configs == null || configs.size() < MIN_MODS) {
			tracker.loadConfigs(type, configBasePath);
			return;
		}

		// Group by modId so every mod's own configs stay strictly ordered while distinct mods run in parallel.
		Map<String, List<ModConfig>> byMod = new LinkedHashMap<>();
		for (ModConfig cfg : configs) {
			byMod.computeIfAbsent(cfg.getModId(), k -> new ArrayList<>(2)).add(cfg);
		}
		if (byMod.size() < MIN_MODS) {
			tracker.loadConfigs(type, configBasePath);
			return;
		}

		Executor parallel = ModWorkManager.parallelExecutor();
		ClassLoader callerLoader = Thread.currentThread().getContextClassLoader();
		AtomicReference<Throwable> firstError = new AtomicReference<>();
		List<CompletableFuture<Void>> futures = new ArrayList<>(byMod.size());

		for (List<ModConfig> modConfigs : byMod.values()) {
			futures.add(CompletableFuture.runAsync(() -> {
				if (firstError.get() != null) {
					return;
				}
				Thread current = Thread.currentThread();
				ClassLoader previous = current.getContextClassLoader();
				if (callerLoader != null && previous != callerLoader) {
					current.setContextClassLoader(callerLoader);
				}
				try {
					for (int i = 0; i < modConfigs.size(); i++) {
						if (firstError.get() != null) {
							return;
						}
						OPEN_CONFIG_METHOD.invoke(null, modConfigs.get(i), configBasePath, null);
					}
				} catch (InvocationTargetException ite) {
					Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
					firstError.compareAndSet(null, cause);
				} catch (Throwable t) {
					firstError.compareAndSet(null, t);
				} finally {
					if (callerLoader != null && previous != callerLoader) {
						current.setContextClassLoader(previous);
					}
				}
			}, parallel));
		}

		CompletableFuture.allOf(futures.toArray(new CompletableFuture<?>[0])).join();

		Throwable fatal = firstError.get();
		if (fatal != null) {
			if (fatal instanceof RuntimeException re) {
				throw re;
			}
			if (fatal instanceof Error err) {
				throw err;
			}
			throw new RuntimeException(fatal);
		}
	}
}
