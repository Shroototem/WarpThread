package shroototem.warpthread.layer0;

import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.EnumSet;
import org.objectweb.asm.Type;
import org.spongepowered.asm.launch.MixinLaunchPlugin;
import org.spongepowered.asm.launch.MixinLaunchPluginLegacy;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

/**
 * Takes the place of Mixin's own step in the loader and works with the same state. Mixin has the loader take
 * every single class apart, only to find out afterwards that nearly all of them have no mixins. This says so
 * before, without the lock that Mixin holds for all loading threads. Everything else is left to Mixin.
 */
final class IndexedMixinPlugin extends MixinLaunchPlugin {
	private static final EnumSet<ILaunchPluginService.Phase> NOTHING_TO_DO = EnumSet.noneOf(ILaunchPluginService.Phase.class);

	private final MixinTargetIndexer indexer;
	private final ClassLoadRecorder recorder;

	IndexedMixinPlugin(MixinLaunchPlugin original, IMixinTransformer transformer) throws ReflectiveOperationException {
		if (original.getClass() != MixinLaunchPlugin.class) {
			throw new ReflectiveOperationException("Unknown mixin plugin " + original.getClass().getName());
		}
		for (Field field : MixinLaunchPluginLegacy.class.getDeclaredFields()) {
			if (!Modifier.isStatic(field.getModifiers())) {
				field.setAccessible(true);
				field.set(this, field.get(original));
			}
		}
		Field processors = MixinLaunchPluginLegacy.class.getDeclaredField("processors");
		processors.setAccessible(true);
		this.indexer = new MixinTargetIndexer(transformer, null);
		// Mixin holds the list of its processors as a lock for as long as it works on a class.
		this.recorder = new ClassLoadRecorder(processors.get(this));

		// Loads everything that is needed while classes load, which must not happen for the first time then.
		Type unknown = Type.getObjectType("shroototem/warpthread/NotLoaded");
		new ClassLoadRecorder(new Object()).onClassLoad(unknown);
		this.indexer.isUntouched(MixinEnvironment.getCurrentEnvironment(), unknown.getClassName());
	}

	MixinTargetIndex index() {
		return this.indexer.index();
	}

	ClassLoadRecorder recorder() {
		return this.recorder;
	}

	@Override
	public EnumSet<Phase> handlesClass(Type classType, boolean isEmpty, String reason) {
		if (!isEmpty && !"mixin".equals(reason)) {
			if ("classloading".equals(reason)) {
				this.recorder.onClassLoad(classType);
			}
			if (this.indexer.isUntouched(MixinEnvironment.getCurrentEnvironment(), classType.getClassName())) {
				return NOTHING_TO_DO;
			}
		}
		return super.handlesClass(classType, isEmpty, reason);
	}

	/** Mixin was built for an older loader and leaves this one out of sight, which a new class may not do. */
	@Override
	public void initializeLaunch(ITransformerLoader transformerLoader) {
		super.initializeLaunch(transformerLoader);
	}
}
