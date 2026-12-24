package shroototem.warpthread.layer1;

import java.io.IOException;
import java.lang.module.ModuleReader;
import java.lang.module.ModuleReference;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarFile;
import net.minecraftforge.securemodules.SecureModuleClassLoader;
import net.minecraftforge.unsafe.UnsafeHacks;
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
	private static final String READER = "net.minecraftforge.securemodules.SecureModuleFinder$Reader";
	private static final int MIN_CPUS = 4;
	private static final int MAX_WORKERS = 4;
	private static final int MIN_MODULES = 16;
	private static final AtomicBoolean ATTEMPTED = new AtomicBoolean(false);

	private ResourceLookupFilter() {
	}

	public static void install(ClassLoader loader) {
		int cpus = Runtime.getRuntime().availableProcessors();
		if (!ATTEMPTED.compareAndSet(false, true) || cpus < MIN_CPUS
			|| !(loader instanceof SecureModuleClassLoader modules)) {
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
	static int install(SecureModuleClassLoader loader, int workers, int minModules) throws ReflectiveOperationException {
		long start = System.nanoTime();
		// The loader does not open its classes for reflection, so this goes through the helper Forge itself uses.
		Map<String, ModuleReference> known =
			UnsafeHacks.getField(SecureModuleClassLoader.class.getDeclaredField("ourModules"), loader);
		Map<ModuleReference, ModuleReader> readers =
			UnsafeHacks.getField(SecureModuleClassLoader.class.getDeclaredField("moduleReaders"), loader);
		List<ModuleReference> modules = new ArrayList<>(known.values());
		if (modules.size() < minModules) {
			return 0;
		}
		AtomicInteger cursor = new AtomicInteger();
		AtomicInteger filtered = new AtomicInteger();
		Runnable work = () -> {
			for (int i = cursor.getAndIncrement(); i < modules.size(); i = cursor.getAndIncrement()) {
				try {
					if (filter(modules.get(i), readers)) {
						filtered.incrementAndGet();
					}
				} catch (IOException | RuntimeException e) {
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

	private static boolean filter(ModuleReference module, Map<ModuleReference, ModuleReader> readers) throws IOException {
		Path path = jarOf(module.location().orElse(null));
		if (path == null) {
			return false;
		}
		JarNameFilter names;
		try (JarFile jar = new JarFile(path.toFile(), false)) {
			names = JarNameFilter.withFolders(jar);
		}
		ModuleReader reader = readers.get(module);
		if (reader == null) {
			ModuleReader opened = module.open();
			reader = readers.putIfAbsent(module, opened);
			reader = reader != null ? reader : opened;
		}
		return names != null
			&& reader.getClass().getName().equals(READER)
			&& readers.replace(module, reader, new FilteredModuleReader(reader, names));
	}

	/** The one jar file that a module consists of, or null if it is put together in another way. */
	static Path jarOf(URI location) {
		if (location == null || !"jar".equalsIgnoreCase(location.getScheme())) {
			return null;
		}
		String text = location.getRawSchemeSpecificPart();
		if (!text.startsWith("file:") || !text.endsWith("!/") || text.indexOf("!/") != text.length() - 2) {
			return null;
		}
		Path path = Path.of(URI.create(text.substring(0, text.length() - 2)));
		return Files.isRegularFile(path) ? path : null;
	}
}
