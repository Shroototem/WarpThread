package shroototem.warpthread.layer1;

import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import shroototem.warpthread.layer0.Clamp;

/**
 * Lists the namespaces of one directory side by side. The game goes through them one after the other, which
 * takes long with hundreds of mods. The helpers are threads of our own, because the game's own workers all
 * have something to do at that point.
 */
public final class NamespaceListing {
	private static final int MIN_NAMESPACES = 32;
	private static final int MIN_CPUS = 8;
	private static final int HELPERS = Clamp.of(Runtime.getRuntime().availableProcessors() / 4, 1, 6);
	private static final AtomicInteger THREAD_NUMBER = new AtomicInteger();
	private static final ThreadPoolExecutor POOL = createPool();
	private static final ThreadLocal<Predicate<Identifier>> SHAREABLE = new ThreadLocal<>();

	private NamespaceListing() {
	}

	private static ThreadPoolExecutor createPool() {
		ThreadPoolExecutor pool = new ThreadPoolExecutor(HELPERS, HELPERS, 5L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), task -> {
			Thread thread = new Thread(task, "WarpThread-Namespaces-" + THREAD_NUMBER.incrementAndGet());
			thread.setDaemon(true);
			thread.setContextClassLoader(NamespaceListing.class.getClassLoader());
			return thread;
		});
		pool.allowCoreThreadTimeOut(true);
		return pool;
	}

	/** Names the filter that this thread is about to list with and that several threads may use. */
	public static void allowSharing(Predicate<Identifier> filter) {
		if (filter == null) {
			SHAREABLE.remove();
		} else {
			SHAREABLE.set(filter);
		}
	}

	/**
	 * @return the matching files for each namespace, or null if it is not worth it or the filter may only be
	 *         used by its own thread. A namespace that failed is left out, so that the game lists it itself
	 *         and gets the error.
	 */
	public static Map<FallbackResourceManager, Map<Identifier, Resource>> list(
		Collection<FallbackResourceManager> namespaces,
		String directory,
		Predicate<Identifier> filter
	) {
		if (filter == null || filter != SHAREABLE.get() || namespaces.size() < MIN_NAMESPACES || Runtime.getRuntime().availableProcessors() < MIN_CPUS) {
			return null;
		}
		List<FallbackResourceManager> managers = List.copyOf(namespaces);
		int count = managers.size();
		AtomicReferenceArray<Map<Identifier, Resource>> found = new AtomicReferenceArray<>(count);
		AtomicInteger cursor = new AtomicInteger();
		CountDownLatch remaining = new CountDownLatch(count);
		Runnable work = () -> {
			for (int i = cursor.getAndIncrement(); i < count; i = cursor.getAndIncrement()) {
				try {
					found.set(i, managers.get(i).listResources(directory, filter));
				} catch (RuntimeException | LinkageError ignored) {
					// Listed again by the game.
				} finally {
					remaining.countDown();
				}
			}
		};
		try {
			for (int i = 0; i < HELPERS; i++) {
				POOL.execute(work);
			}
		} catch (RejectedExecutionException ignored) {
			// The caller does the work.
		}
		work.run();
		try {
			remaining.await();
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
			return null;
		}
		Map<FallbackResourceManager, Map<Identifier, Resource>> result = new IdentityHashMap<>(count * 2);
		for (int i = 0; i < count; i++) {
			if (found.get(i) != null) {
				result.put(managers.get(i), found.get(i));
			}
		}
		return result;
	}

	/**
	 * Same as {@link #list} for {@code listResourceStacks}.
	 */
	public static Map<FallbackResourceManager, Map<Identifier, List<Resource>>> listStacks(
		Collection<FallbackResourceManager> namespaces,
		String directory,
		Predicate<Identifier> filter
	) {
		if (filter == null || filter != SHAREABLE.get() || namespaces.size() < MIN_NAMESPACES || Runtime.getRuntime().availableProcessors() < MIN_CPUS) {
			return null;
		}
		List<FallbackResourceManager> managers = List.copyOf(namespaces);
		int count = managers.size();
		AtomicReferenceArray<Map<Identifier, List<Resource>>> found = new AtomicReferenceArray<>(count);
		AtomicInteger cursor = new AtomicInteger();
		CountDownLatch remaining = new CountDownLatch(count);
		Runnable work = () -> {
			for (int i = cursor.getAndIncrement(); i < count; i = cursor.getAndIncrement()) {
				try {
					found.set(i, managers.get(i).listResourceStacks(directory, filter));
				} catch (RuntimeException | LinkageError ignored) {
					// Listed again by the game.
				} finally {
					remaining.countDown();
				}
			}
		};
		try {
			for (int i = 0; i < HELPERS; i++) {
				POOL.execute(work);
			}
		} catch (RejectedExecutionException ignored) {
			// The caller does the work.
		}
		work.run();
		try {
			remaining.await();
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
			return null;
		}
		Map<FallbackResourceManager, Map<Identifier, List<Resource>>> result = new IdentityHashMap<>(count * 2);
		for (int i = 0; i < count; i++) {
			if (found.get(i) != null) {
				result.put(managers.get(i), found.get(i));
			}
		}
		return result;
	}
}
