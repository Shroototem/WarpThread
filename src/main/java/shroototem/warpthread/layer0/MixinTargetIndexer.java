package shroototem.warpthread.layer0;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

/**
 * Collects the targets of all mixins, so that classes no mixin can touch are recognised without Mixin's help.
 * Mixin answers that question by walking the configs of every mod, for every class, under one global lock
 * that all loading threads share.
 *
 * <p>The answer is only used once Mixin has prepared all configs and has applied its first mixin. From then
 * on it accepts no further configs in the same environment, so the set of targets is final.
 */
final class MixinTargetIndexer {
	private static final String PACKAGE = "org.spongepowered.asm.mixin.transformer.";

	private final Object lock;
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

	/**
	 * @param lock what Mixin holds while it changes its own state, or null for the lock of its processor
	 */
	MixinTargetIndexer(IMixinTransformer transformer, Object lock) throws ReflectiveOperationException {
		if (!transformer.getClass().getName().equals(PACKAGE + "MixinTransformer")) {
			throw new ReflectiveOperationException("Unknown mixin transformer " + transformer.getClass().getName());
		}
		this.processor = field(transformer.getClass(), "processor").get(transformer);
		this.lock = lock != null ? lock : this.processor;
		Class<?> type = this.processor.getClass();
		this.currentEnvironment = field(type, "currentEnvironment");
		this.transformedCount = field(type, "transformedCount");
		this.pendingConfigs = (List<?>) field(type, "pendingConfigs").get(this.processor);
		this.configs = (List<?>) field(type, "configs").get(this.processor);
		this.coprocessors = (List<?>) field(type, "coprocessors").get(this.processor);
		this.nestHosts = field(Class.forName(PACKAGE + "MixinCoprocessorNestHost", false, type.getClassLoader()), "nestHosts");
		// Everything the shortcut needs has to be loaded before it is asked about a class.
		this.currentEnvironment.get(this.processor);
		this.transformedCount.getInt(this.processor);
		new MixinTargetIndex(Set.of("a.B"), Set.of("a."), new ConcurrentHashMap<>(Map.of("c.D", ""))).mayConcern("e.f.G");
	}

	/** Whether it is certain that no mixin has anything to do with this class. */
	boolean isUntouched(MixinEnvironment environment, String name) {
		MixinTargetIndex current = index();
		return current != null
			&& name != null
			&& environment == this.indexedEnvironment
			&& environment == MixinEnvironment.getCurrentEnvironment()
			&& !current.mayConcern(name);
	}

	/** Null while Mixin may still learn about new targets. */
	MixinTargetIndex index() {
		MixinTargetIndex current = this.index;
		return current != null || this.unavailable ? current : tryBuildIndex();
	}

	private MixinTargetIndex tryBuildIndex() {
		try {
			if (this.transformedCount.getInt(this.processor) == 0) {
				return null;
			}
		} catch (IllegalAccessException e) {
			this.unavailable = true;
			return null;
		}
		synchronized (this.lock) {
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
						// These only answer for mixin classes and classes inside them, which the packages cover.
						case PACKAGE + "MixinCoprocessorPassthrough", PACKAGE + "MixinCoprocessorAccessor",
							PACKAGE + "MixinCoprocessorSyntheticInner" -> {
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

	private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}
}
