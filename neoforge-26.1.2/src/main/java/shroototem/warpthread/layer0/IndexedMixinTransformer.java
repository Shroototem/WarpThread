package shroototem.warpthread.layer0;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

/**
 * Forwards everything to Mixin, except that classes no mixin can touch are recognised without Mixin's help.
 * Mixin answers that question by walking the configs of every mod, for every class, under one global lock
 * that all loading threads share.
 *
 * <p>The shortcut is only used once Mixin has prepared all configs and has applied its first mixin. From then
 * on it accepts no further configs in the same environment, so the set of targets is final.
 */
final class IndexedMixinTransformer implements IMixinTransformer {
	private static final String PACKAGE = "org.spongepowered.asm.mixin.transformer.";

	private final IMixinTransformer delegate;
	private final Object processor;
	private final Field currentEnvironment;
	private final Field transformedCount;
	private final List<?> pendingConfigs;
	private final List<?> configs;
	private final List<?> coprocessors;
	private final Field nestHosts;

	private volatile MixinEnvironment indexedEnvironment;
	private volatile MixinTargetIndex index;
	private volatile boolean unavailable;

	IndexedMixinTransformer(IMixinTransformer delegate) throws ReflectiveOperationException {
		if (!delegate.getClass().getName().equals(PACKAGE + "MixinTransformer")) {
			throw new ReflectiveOperationException("Unknown mixin transformer " + delegate.getClass().getName());
		}
		this.delegate = delegate;
		this.processor = LoaderTransformCache.field(delegate.getClass(), "processor").get(delegate);
		Class<?> type = this.processor.getClass();
		this.currentEnvironment = LoaderTransformCache.field(type, "currentEnvironment");
		this.transformedCount = LoaderTransformCache.field(type, "transformedCount");
		this.pendingConfigs = (List<?>) LoaderTransformCache.field(type, "pendingConfigs").get(this.processor);
		this.configs = (List<?>) LoaderTransformCache.field(type, "configs").get(this.processor);
		this.coprocessors = (List<?>) LoaderTransformCache.field(type, "coprocessors").get(this.processor);
		this.nestHosts = LoaderTransformCache.field(
			Class.forName(PACKAGE + "MixinCoprocessorNestHost", false, type.getClassLoader()), "nestHosts");
		// Everything the shortcut needs has to be loaded before it is asked about a class.
		this.currentEnvironment.get(this.processor);
		this.transformedCount.getInt(this.processor);
		new MixinTargetIndex(Set.of("a.B"), Set.of("a."), new ConcurrentHashMap<>(Map.of("c.D", ""))).mayConcern("e.f.G");
	}

	@Override
	public boolean couldTransformClass(MixinEnvironment environment, String name) {
		MixinTargetIndex current = index();
		if (current != null
			&& name != null
			&& environment == this.indexedEnvironment
			&& environment == MixinEnvironment.getCurrentEnvironment()
			&& !current.mayConcern(name)) {
			return false;
		}
		return this.delegate.couldTransformClass(environment, name);
	}

	/** Null while Mixin may still learn about new targets. */
	MixinTargetIndex index() {
		MixinTargetIndex current = this.index;
		return current != null || this.unavailable ? current : tryBuildIndex();
	}

	private MixinTargetIndex tryBuildIndex() {
		// Mixin guards its own state with this same lock.
		synchronized (this.delegate) {
			if (this.index != null || this.unavailable) {
				return this.index;
			}
			try {
				if (!this.pendingConfigs.isEmpty() || this.transformedCount.getInt(this.processor) == 0) {
					return null;
				}
				Set<String> targets = new HashSet<>();
				Set<String> packages = new HashSet<>();
				for (Object entry : this.configs) {
					IMixinConfig config = (IMixinConfig) entry;
					targets.addAll(config.getTargets());
					String mixinPackage = config.getMixinPackage();
					if (mixinPackage != null && !mixinPackage.isEmpty()) {
						if (!mixinPackage.endsWith(".")) {
							this.unavailable = true;
							return null;
						}
						packages.add(mixinPackage);
					}
				}
				Map<String, Object> liveNestHosts = null;
				for (Object coprocessor : this.coprocessors) {
					switch (coprocessor.getClass().getName()) {
						// The accessor one only answers for mixin classes, which the packages cover.
						case PACKAGE + "MixinCoprocessorPassthrough", PACKAGE + "MixinCoprocessorAccessor" -> {
						}
						case PACKAGE + "MixinCoprocessorNestHost" -> {
							@SuppressWarnings("unchecked")
							Map<String, Object> hosts = (Map<String, Object>) this.nestHosts.get(coprocessor);
							liveNestHosts = new ConcurrentHashMap<>(hosts);
							this.nestHosts.set(coprocessor, liveNestHosts);
						}
						default -> {
							this.unavailable = true;
							return null;
						}
					}
				}
				if (liveNestHosts == null) {
					this.unavailable = true;
					return null;
				}
				this.indexedEnvironment = (MixinEnvironment) this.currentEnvironment.get(this.processor);
				this.index = new MixinTargetIndex(targets, packages, liveNestHosts);
				return this.index;
			} catch (ReflectiveOperationException | RuntimeException e) {
				this.unavailable = true;
				return null;
			}
		}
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
	public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
		return this.delegate.transformClassBytes(name, transformedName, basicClass);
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
