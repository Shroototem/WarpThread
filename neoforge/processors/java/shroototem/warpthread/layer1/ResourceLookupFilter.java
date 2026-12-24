package shroototem.warpthread.layer1;

import java.lang.module.ModuleReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;
import net.neoforged.fml.classloading.ModuleClassLoader;
import net.neoforged.fml.jarcontents.JarFileContents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.Clamp;

/**
 * Speeds up {@code ClassLoader.getResource}, {@code getResources} and {@code ServiceLoader} with many mods.
 * For a file outside the Java packages the loader searches the jars of all mods one after another, which adds
 * up when a mod reads hundreds of files that way. Helper threads collect the file names of every jar, after
 * which the jars that cannot have the file are skipped.
 *
 * <p>The search itself stays with the loader: same jars, same order, same results. If the loader does not look
 * as expected, nothing is touched.
 */
public final class ResourceLookupFilter {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_CPUS = 4;
	private static final int MAX_WORKERS = 4;
	private static final int MIN_MODULES = 16;
	private static final AtomicBoolean ATTEMPTED = new AtomicBoolean(false);

	private ResourceLookupFilter() {
	}

	public static void install(ClassLoader loader) {
		int cpus = Runtime.getRuntime().availableProcessors();
		if (!ATTEMPTED.compareAndSet(false, true) || cpus < MIN_CPUS
			|| !(loader instanceof ModuleClassLoader modules)) {
			return;
		}
		Thread starter = new Thread(() -> {
			try {
				install(modules, Clamp.of(cpus / 4, 1, MAX_WORKERS), MIN_MODULES);
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				LOGGER.warn("[WarpThread] Resource lookup filter is off, the loader looks different than expected", e);
			}
		}, "WarpThread-ResourceFilter");
		starter.setDaemon(true);
		starter.start();
	}

	/** Returns how many jars got a filter. */
	static int install(ModuleClassLoader loader, int workers, int minModules) throws ReflectiveOperationException {
		long start = System.nanoTime();
		Access access = new Access(loader);
		List<Object> modules = new ArrayList<>(access.modules.values());
		if (modules.size() < minModules) {
			return 0;
		}
		AtomicInteger cursor = new AtomicInteger();
		AtomicInteger filtered = new AtomicInteger();
		Runnable work = () -> {
			for (int i = cursor.getAndIncrement(); i < modules.size(); i = cursor.getAndIncrement()) {
				try {
					if (access.filter(modules.get(i))) {
						filtered.incrementAndGet();
					}
				} catch (ReflectiveOperationException | RuntimeException e) {
					// This jar is searched as before.
					LOGGER.debug("[WarpThread] No resource lookup filter for {}", modules.get(i), e);
				}
			}
		};
		List<Thread> helpers = new ArrayList<>();
		for (int i = 1; i < workers; i++) {
			Thread helper = new Thread(work, "WarpThread-ResourceFilter-" + i);
			helper.setDaemon(true);
			helper.start();
			helpers.add(helper);
		}
		work.run();
		for (Thread helper : helpers) {
			try {
				helper.join();
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		LOGGER.info("[WarpThread] Resource lookup filter ready for {} of {} jars ({} ms)",
			filtered.get(), modules.size(), (System.nanoTime() - start) / 1_000_000L);
		return filtered.get();
	}

	/** Everything that depends on how the loader is built. */
	private static final class Access {
		final Map<?, ?> modules;
		private final Method getReader;
		private final Field cachedReader;
		private final Class<?> readerClass;
		private final Field contents;
		private final Field jarFile;

		Access(ModuleClassLoader loader) throws ReflectiveOperationException {
			this.modules = (Map<?, ?>) field(ModuleClassLoader.class, "moduleInfoCache").get(loader);
			ClassLoader fml = ModuleClassLoader.class.getClassLoader();
			Class<?> info = Class.forName(ModuleClassLoader.class.getName() + "$ModuleInfo", false, fml);
			this.getReader = info.getDeclaredMethod("getReader");
			this.getReader.setAccessible(true);
			this.cachedReader = field(info, "cachedReader");
			this.readerClass = Class.forName(ModuleClassLoader.class.getPackageName() + ".JarContentsModuleReader", false, fml);
			this.contents = field(this.readerClass, "contents");
			this.jarFile = field(JarFileContents.class, "jarFile");
		}

		boolean filter(Object module) throws ReflectiveOperationException {
			ModuleReader reader = (ModuleReader) this.getReader.invoke(module);
			if (reader.getClass() != this.readerClass || !(this.contents.get(reader) instanceof JarFileContents jar)) {
				return false;
			}
			JarNameFilter names = JarNameFilter.of((JarFile) this.jarFile.get(jar));
			if (this.cachedReader.get(module) != reader) {
				return false;
			}
			this.cachedReader.set(module, new FilteredModuleReader(reader, names));
			return true;
		}

		private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
			Field field = owner.getDeclaredField(name);
			field.setAccessible(true);
			return field;
		}
	}
}
