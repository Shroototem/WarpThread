package shroototem.warpthread.layer0;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import net.neoforged.accesstransformer.AccessTransformerEngineImpl;
import net.neoforged.accesstransformer.AccessTransformerList;
import net.neoforged.fml.classloading.transformation.ClassProcessorAuditLog;
import net.neoforged.fml.classloading.transformation.ClassProcessorSet;
import net.neoforged.fml.classloading.transformation.ClassTransformer;
import net.neoforged.fml.classloading.transformation.TransformingClassLoader;
import net.neoforged.fml.common.asm.AccessTransformerService;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.mixin.FMLMixinClassProcessor;
import net.neoforged.fml.loading.mixin.FMLMixinService;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.objectweb.asm.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.MixinService;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.layer5.PostMixinBytecodeCache;

/**
 * Removes costs FML pays again for every class and every mod event: rebuilding the access transformer target
 * set, asking mods' class processors for names that they rebuild on each call, walking every mod's mixin
 * configs to find out that a class has no mixins, and writing trace messages that no log accepts. Which processors run, in which order, and what they do is unchanged.
 *
 * <p>Must run before the bulk of class loading, so it is called from the mixin plugin. If the loader does not
 * look exactly as expected, nothing is touched. {@code -Dwarpthread.loaderCache=false} turns it off.
 */
public final class LoaderTransformCache {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final AtomicBoolean ATTEMPTED = new AtomicBoolean(false);

	private static volatile IndexedMixinTransformer mixinTransformer;
	private static volatile ClassLoadRecorder recorder;
	private static volatile MixinClassPrefetch mixinPrefetch;
	private static volatile CachedClassTransformer cachedTransformer;
	private static volatile List<String> installedProcessorNames = List.of();

	private LoaderTransformCache() {
	}

	/** Tells which classes mixins may change. Empty if that is not known for certain. */
	public static Optional<Predicate<String>> mixinTargets() {
		IndexedMixinTransformer transformer = mixinTransformer;
		MixinTargetIndex index = transformer == null ? null : transformer.index();
		return index == null ? Optional.empty() : Optional.of(index::mayConcern);
	}

	/** The record of loaded classes, or null if there is none. */
	public static ClassLoadRecorder recorder() {
		return recorder;
	}

	/** Ordered names of all installed FML ClassProcessors for Layer 5 fingerprinting. */
	public static List<String> processorNames() {
		return installedProcessorNames;
	}

	public static boolean hasBytecodeHook() {
		return cachedTransformer != null;
	}

	public static boolean activateBytecodeCache(PostMixinBytecodeCache cache) {
		CachedClassTransformer hook = cachedTransformer;
		if (hook == null || cache == null) {
			return false;
		}
		hook.activate(cache);
		return true;
	}

	public static void deactivateBytecodeCache() {
		CachedClassTransformer hook = cachedTransformer;
		if (hook != null) {
			hook.deactivate();
		}
	}

	public static Set<String> cachedClassNames() {
		CachedClassTransformer hook = cachedTransformer;
		return hook == null ? Set.of() : hook.cachedClassNames();
	}

	public static void install(ClassLoader loader) {
		if (!ATTEMPTED.compareAndSet(false, true) || "false".equals(System.getProperty("warpthread.loaderCache"))) {
			return;
		}
		try {
			if (!(loader instanceof TransformingClassLoader)) {
				return;
			}
			long start = System.nanoTime();
			Field transformerField = field(TransformingClassLoader.class, "classTransformer");
			Object transformer = transformerField.get(loader);
			ClassProcessorSet set = (ClassProcessorSet) field(ClassTransformer.class, "processors").get(transformer);
			ClassProcessorAuditLog auditTrail =
				(ClassProcessorAuditLog) field(ClassTransformer.class, "auditTrail").get(transformer);
			Field sortedField = field(ClassProcessorSet.class, "sortedProcessors");
			@SuppressWarnings("unchecked")
			List<ClassProcessor> sorted = (List<ClassProcessor>) sortedField.get(set);

			boolean indexed = false;
			boolean mixinIndexed = false;
			Set<String> mixinLoadedClasses = null;
			List<String> procNames = new ArrayList<>(sorted.size());
			for (ClassProcessor processor : sorted) {
				procNames.add(processor.name() + ":" + processor.getClass().getName());
				if (processor.getClass() == AccessTransformerService.class) {
					indexed = indexAccessTransformers((AccessTransformerService) processor);
				} else if (processor.getClass() == FMLMixinClassProcessor.class) {
					FMLMixinClassProcessor mixinProc = (FMLMixinClassProcessor) processor;
					mixinIndexed = indexMixinTargets(mixinProc);
					mixinLoadedClasses = extractMixinLoadedClasses(mixinProc);
				}
			}
			installedProcessorNames = List.copyOf(procNames);

			List<ClassProcessor> replaced = withFixedNames(sorted);
			int renamed = countFixedNames(replaced);
			replaced = withRecorder(replaced);
			sortedField.set(set, replaced);

			boolean silenced = DiscardedTraceLogging.silence();
			boolean busFast = FastBusLockHelper.optimizeEventListenerFactories();
			prefetchMixinClasses();
			LOGGER.info("[WarpThread] Class loading: access transformer index {}, mixin target index {}, {} of {} class processor names cached, unwritten event traces {}, event bus lock helper {} ({} ms)",
				indexed ? "on" : "off", mixinIndexed ? "on" : "off", renamed, sorted.size(), silenced ? "off" : "kept", busFast ? "fast" : "default", (System.nanoTime() - start) / 1_000_000L);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			LOGGER.warn("[WarpThread] Class loading shortcuts are off, the loader looks different than expected", e);
		}
	}

	private static boolean indexAccessTransformers(AccessTransformerService service) throws ReflectiveOperationException {
		Object engine = field(AccessTransformerService.class, "engine").get(service);
		if (engine.getClass() != AccessTransformerEngineImpl.class) {
			return false;
		}
		Field listField = field(AccessTransformerEngineImpl.class, "masterList");
		AccessTransformerList original = (AccessTransformerList) listField.get(engine);
		if (original.getClass() != AccessTransformerList.class) {
			return false;
		}
		IndexedAccessTransformerList indexed = new IndexedAccessTransformerList(original);
		if (!matches(original, indexed)) {
			LOGGER.warn("[WarpThread] Access transformer index disagrees with the loader, leaving it off");
			return false;
		}
		listField.set(engine, indexed);
		return true;
	}

	private static boolean indexMixinTargets(FMLMixinClassProcessor processor) {
		try {
			Field transformerField = field(FMLMixinClassProcessor.class, "transformer");
			IMixinTransformer original = (IMixinTransformer) transformerField.get(processor);
			IndexedMixinTransformer indexed = new IndexedMixinTransformer(original);
			transformerField.set(processor, indexed);
			recorder = new ClassLoadRecorder(original);
			mixinTransformer = indexed;
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOGGER.warn("[WarpThread] Mixin target index is off, Mixin looks different than expected", e);
			return false;
		}
	}

	/** Starts parsing the classes that Mixin read last time. */
	private static void prefetchMixinClasses() {
		if (!(MixinService.getService() instanceof FMLMixinService service)) {
			return;
		}
		MixinClassPrefetch prefetch = new MixinClassPrefetch(service.getBytecodeProvider());
		prefetch.start(MixinClassPrefetch.read(cacheDir().resolve(MixinClassPrefetch.FILE)), Runtime.getRuntime().availableProcessors());
		service.setBytecodeProvider(prefetch);
		mixinPrefetch = prefetch;
	}

	private static Path cacheDir() {
		return FMLPaths.GAMEDIR.get().toAbsolutePath().normalize().resolve(".cache").resolve(WarpThread.MOD_ID);
	}

	/** Remembers what Mixin read in this start for the next one. */
	public static void saveMixinClasses() {
		MixinClassPrefetch prefetch = mixinPrefetch;
		if (prefetch == null) {
			return;
		}
		prefetch.stop();
		Path file = cacheDir().resolve(MixinClassPrefetch.FILE);
		List<String> keys = prefetch.requested();
		try {
			if (!keys.equals(MixinClassPrefetch.read(file))) {
				MixinClassPrefetch.write(file, keys);
			}
		} catch (IOException e) {
			LOGGER.warn("[WarpThread] Could not save the list of classes Mixin reads: {}", e.toString());
		}
	}

	/** Also loads every class the lookups need, which must not happen while they serve a class load. */
	static boolean matches(AccessTransformerList original, IndexedAccessTransformerList indexed) {
		if (!original.getTargets().equals(indexed.getTargets())) {
			return false;
		}
		List<String> names = indexed.classNames();
		int step = Math.max(1, names.size() / 8);
		for (int i = 0; i < names.size(); i += step) {
			Type type = Type.getObjectType(names.get(i).replace('.', '/'));
			if (!original.getTransformersForTarget(type).equals(indexed.getTransformersForTarget(type))) {
				return false;
			}
		}
		Type unknown = Type.getObjectType("shroototem/warpthread/NotATarget");
		return original.getTransformersForTarget(unknown).equals(indexed.getTransformersForTarget(unknown))
			&& original.containsClassTarget(unknown) == indexed.containsClassTarget(unknown);
	}

	static List<ClassProcessor> withFixedNames(List<ClassProcessor> processors) {
		List<ClassProcessor> result = new ArrayList<>(processors.size());
		for (ClassProcessor processor : processors) {
			ProcessorName name = processor.name();
			ProcessorName again = processor.name();
			result.add(name != again && name.equals(again) ? new FixedNameClassProcessor(processor, name) : processor);
		}
		return List.copyOf(result);
	}

	private static List<ClassProcessor> withRecorder(List<ClassProcessor> processors) {
		ClassLoadRecorder target = recorder;
		if (target == null || processors.isEmpty()) {
			return processors;
		}
		// Loads everything the recorder needs, which must not happen while it is told about a class.
		ClassLoadRecorder rehearsal = new ClassLoadRecorder(new Object());
		rehearsal.onClassLoad(Type.getObjectType("shroototem/warpthread/NotLoaded"));

		List<ClassProcessor> result = new ArrayList<>(processors);
		ClassProcessor last = result.removeLast();
		result.add(new RecordingClassProcessor(last, last.name(), target));
		return List.copyOf(result);
	}

	private static int countFixedNames(List<ClassProcessor> processors) {
		int count = 0;
		for (ClassProcessor processor : processors) {
			if (processor instanceof FixedNameClassProcessor) {
				count++;
			}
		}
		return count;
	}

	@SuppressWarnings("unchecked")
	private static Set<String> extractMixinLoadedClasses(FMLMixinClassProcessor processor) {
		try {
			Object tracker = field(FMLMixinClassProcessor.class, "classTracker").get(processor);
			if (tracker == null) {
				return null;
			}
			Object loaded = field(tracker.getClass(), "loadedClasses").get(tracker);
			return loaded instanceof Set<?> set ? (Set<String>) set : null;
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOGGER.debug("[WarpThread] Could not access FMLClassTracker.loadedClasses", e);
			return null;
		}
	}

	static Field field(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}
}
