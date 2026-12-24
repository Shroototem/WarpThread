package shroototem.warpthread.layer5;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer3.ClassPrefetchService;

public final class WarpThreadMixinTransformer implements IMixinTransformer {
	private final IMixinTransformer delegate;
	private final LayerState layerState;
	private final ClassPrefetchService prefetchService;
	private final PostMixinBytecodeCache bytecodeCache;
	private final AtomicBoolean active;
	private final Runnable onLaunchStart;
	private final boolean fastPathEnabled;
	private final Set<String> allTransformableTargets;
	private final Set<String> mixinPackages;
	private final IntSupplier unvisitedCountSupplier;

	public WarpThreadMixinTransformer(
		IMixinTransformer delegate,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache
	) {
		this(delegate, layerState, prefetchService, bytecodeCache, true, null, false, Set.of(), Set.of());
	}

	public WarpThreadMixinTransformer(
		IMixinTransformer delegate,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		boolean startActive,
		Runnable onLaunchStart
	) {
		this(delegate, layerState, prefetchService, bytecodeCache, startActive, onLaunchStart, false, Set.of(), Set.of());
	}

	public WarpThreadMixinTransformer(
		IMixinTransformer delegate,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		boolean startActive,
		Runnable onLaunchStart,
		boolean fastPathEnabled,
		Set<String> allTransformableTargets,
		Set<String> mixinPackages
	) {
		this(
			delegate,
			layerState,
			prefetchService,
			bytecodeCache,
			startActive,
			onLaunchStart,
			fastPathEnabled,
			allTransformableTargets,
			mixinPackages,
			Mixins::getUnvisitedCount
		);
	}

	WarpThreadMixinTransformer(
		IMixinTransformer delegate,
		LayerState layerState,
		ClassPrefetchService prefetchService,
		PostMixinBytecodeCache bytecodeCache,
		boolean startActive,
		Runnable onLaunchStart,
		boolean fastPathEnabled,
		Set<String> allTransformableTargets,
		Set<String> mixinPackages,
		IntSupplier unvisitedCountSupplier
	) {
		this.delegate = delegate;
		this.layerState = layerState;
		this.prefetchService = prefetchService;
		this.bytecodeCache = bytecodeCache;
		this.active = new AtomicBoolean(startActive);
		this.onLaunchStart = onLaunchStart;
		this.fastPathEnabled = fastPathEnabled;
		this.allTransformableTargets = allTransformableTargets == null ? Set.of() : Set.copyOf(allTransformableTargets);
		this.mixinPackages = normalizePackages(mixinPackages);
		this.unvisitedCountSupplier = unvisitedCountSupplier == null ? Mixins::getUnvisitedCount : unvisitedCountSupplier;
	}

	private static Set<String> normalizePackages(Set<String> raw) {
		if (raw == null || raw.isEmpty()) {
			return Set.of();
		}
		Set<String> out = new HashSet<>(raw.size());
		for (String pkg : raw) {
			if (pkg == null || pkg.isBlank()) {
				continue;
			}
			String dot = pkg.replace('/', '.');
			while (dot.endsWith(".")) {
				dot = dot.substring(0, dot.length() - 1);
			}
			if (!dot.isEmpty()) {
				out.add(dot);
			}
		}
		return Set.copyOf(out);
	}

	private static boolean matchesPackageSet(String className, Set<String> packages) {
		if (packages.isEmpty() || className == null) {
			return false;
		}
		int dot = className.lastIndexOf('.');
		while (dot > 0) {
			if (packages.contains(className.substring(0, dot))) {
				return true;
			}
			dot = className.lastIndexOf('.', dot - 1);
		}
		return false;
	}

	public IMixinTransformer delegate() {
		return this.delegate;
	}

	public void activateOnGameLaunch() {
		if (this.active.compareAndSet(false, true) && this.onLaunchStart != null) {
			this.onLaunchStart.run();
		}
	}

	private boolean isKnownUntouchedClass(String name) {
		if (!this.fastPathEnabled || name == null) {
			return false;
		}
		try {
			if (this.unvisitedCountSupplier.getAsInt() > 0) {
				return false;
			}
		} catch (Throwable ignored) {
			return false;
		}
		if (this.allTransformableTargets.contains(name)) {
			return false;
		}
		if (matchesPackageSet(name, this.mixinPackages)) {
			return false;
		}
		return true;
	}

	@Override
	public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
		if (!this.active.get()) {
			if ("net.minecraft.client.main.Main".equals(name) || "net.minecraft.server.Main".equals(name)) {
				activateOnGameLaunch();
			} else {
				return this.delegate.transformClassBytes(name, transformedName, basicClass);
			}
		}

		if (this.prefetchService != null && this.layerState.isEnabled(LayerId.LAYER_3_PREFETCH)) {
			try {
				this.prefetchService.recordLoadedClass(name);
			} catch (Throwable ignored) {
				// Recording must never interfere with class loading.
			}
		}

		if (basicClass != null && isKnownUntouchedClass(name)) {
			if (this.bytecodeCache != null) {
				this.bytecodeCache.recordUntouchedSkip();
			}
			return basicClass;
		}

		boolean useBytecodeCache = this.bytecodeCache != null
			&& this.layerState.isEnabled(LayerId.LAYER_5_BYTECODE)
			&& basicClass != null
			&& name != null;

		if (useBytecodeCache) {
			try {
				byte[] cached = this.bytecodeCache.lookup(name, basicClass);
				if (cached != null) {
					return cached;
				}
			} catch (Throwable ignored) {
				// Instant fallback to standard Mixin transformation.
			}
		}

		byte[] transformed = this.delegate.transformClassBytes(name, transformedName, basicClass);

		if (useBytecodeCache && transformed != null) {
			try {
				this.bytecodeCache.recordTransformed(name, basicClass, transformed);
			} catch (Throwable ignored) {
				// Never disrupt transformation on recording failure.
			}
		}
		return transformed;
	}

	@Override
	public void audit(MixinEnvironment environment) {
		this.delegate.audit(environment);
	}

	@Override
	public List<String> reload(String mixinClass, ClassNode classNode) {
		return this.delegate.reload(mixinClass, classNode);
	}

	@Override
	public boolean computeFramesForClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.computeFramesForClass(environment, name, classNode);
	}

	@Override
	public byte[] transformClass(MixinEnvironment environment, String name, byte[] classBytes) {
		return this.delegate.transformClass(environment, name, classBytes);
	}

	@Override
	public boolean transformClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.transformClass(environment, name, classNode);
	}

	@Override
	public boolean couldTransformClass(MixinEnvironment environment, String name) {
		return this.delegate.couldTransformClass(environment, name);
	}

	@Override
	public byte[] generateClass(MixinEnvironment environment, String name) {
		return this.delegate.generateClass(environment, name);
	}

	@Override
	public boolean generateClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.generateClass(environment, name, classNode);
	}

	@Override
	public IExtensionRegistry getExtensions() {
		return this.delegate.getExtensions();
	}
}
