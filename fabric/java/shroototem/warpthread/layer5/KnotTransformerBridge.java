package shroototem.warpthread.layer5;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer3.ClassPrefetchService;

public final class KnotTransformerBridge {
	private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
	private static volatile WarpThreadMixinTransformer installedTransformer;

	private KnotTransformerBridge() {
	}

	public static boolean install(
		ClassLoader targetClassLoader,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		Logger logger
	) {
		return install(targetClassLoader, layerState, prefetchService, bytecodeCache, null, false, Set.of(), Set.of(), logger);
	}

	public static boolean install(
		ClassLoader targetClassLoader,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		Runnable onGameLaunchStart,
		Logger logger
	) {
		return install(targetClassLoader, layerState, prefetchService, bytecodeCache, onGameLaunchStart, false, Set.of(), Set.of(), logger);
	}

	public static boolean install(
		ClassLoader targetClassLoader,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		Runnable onGameLaunchStart,
		boolean fastPathEnabled,
		Set<String> allTransformableTargets,
		Set<String> mixinPackages,
		Logger logger
	) {
		if (!INSTALLED.compareAndSet(false, true)) {
			return true;
		}
		if (targetClassLoader == null) {
			return false;
		}
		try {
			Class<?> loaderClass = targetClassLoader.getClass();
			if (!loaderClass.getName().equals("net.fabricmc.loader.impl.launch.knot.KnotClassLoader")) {
				logger.info("[WarpThread] Skipping Knot transformer hook (loader={}).", loaderClass.getName());
				return false;
			}
			Field delegateField = loaderClass.getDeclaredField("delegate");
			delegateField.setAccessible(true);
			Object knotDelegate = delegateField.get(targetClassLoader);
			if (knotDelegate == null) {
				return false;
			}
			Field transformerField = knotDelegate.getClass().getDeclaredField("mixinTransformer");
			transformerField.setAccessible(true);
			Object current = transformerField.get(knotDelegate);
			if (!(current instanceof IMixinTransformer original)) {
				logger.warn("[WarpThread] KnotClassDelegate.mixinTransformer unavailable; skipping Layers 3/5 hook.");
				layerState.disable(LayerId.LAYER_5_BYTECODE, "mixinTransformer unavailable");
				return false;
			}
			if (current instanceof WarpThreadMixinTransformer existing) {
				installedTransformer = existing;
				return true;
			}
			boolean startActive = (onGameLaunchStart == null);
			WarpThreadMixinTransformer wrapper = new WarpThreadMixinTransformer(
				original,
				layerState,
				prefetchService,
				bytecodeCache,
				startActive,
				onGameLaunchStart,
				fastPathEnabled,
				allTransformableTargets,
				mixinPackages
			);
			transformerField.set(knotDelegate, wrapper);
			installedTransformer = wrapper;
			logger.info("[WarpThread] Installed Knot transformer bridge (prefetch={}, bytecodeCache={}, deferredActivation={}, fastPath={}).",
				prefetchService != null, bytecodeCache != null, !startActive, fastPathEnabled);
			return true;
		} catch (Throwable t) {
			logger.warn("[WarpThread] Could not install Knot transformer bridge ({}); disabling Layer 5 bytecode cache.",
				t.getMessage());
			layerState.disable(LayerId.LAYER_5_BYTECODE, "Knot bridge unavailable: " + t.getMessage());
			return false;
		}
	}

	public static void notifyGameLaunchStarted() {
		WarpThreadMixinTransformer transformer = installedTransformer;
		if (transformer != null) {
			transformer.activateOnGameLaunch();
		}
	}
}
