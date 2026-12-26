package shroototem.warpthread.layer3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.Clamp;
import shroototem.warpthread.layer0.ClassLoadRecorder;
import shroototem.warpthread.layer0.LoaderTransformCache;
import shroototem.warpthread.layer0.ModpackFingerprint;

/**
 * Loads the classes that the previous start needed on background threads, so that they are ready when the
 * game gets to them. Classes are loaded but not initialized, so none of their own code runs early.
 *
 * <p>The JVM also has to check and link every class before its first use. Two more threads do that for the
 * loaded classes, in the order in which the game will need them.
 *
 * <p>Classes that mixins change all have to go through one lock. A single thread handles those, so that the
 * game never has to queue behind several of ours.
 */
public final class ClassPreloader {
	private static final int MIN_CPUS = 4;
	private static final int MIN_CPUS_FOR_LINKING = 8;
	private static final int LINK_WORKERS = 2;
	private static final int WORK_CHUNK = 64;
	private static final long LINK_WAIT_NANOS = 200_000L;

	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint fingerprint;
	private final Logger logger;
	private final AtomicBoolean started = new AtomicBoolean(false);
	private final LongAdder loadedCount = new LongAdder();
	private final LongAdder failedCount = new LongAdder();
	private final AtomicLong elapsedNanos = new AtomicLong(0L);
	private volatile boolean stopped;
	private volatile List<String> previousOrder = List.of();
	/** The listed classes that are loaded, or could not be. */
	private final Set<String> handled = ConcurrentHashMap.newKeySet();
	/** The listed classes that no installed mod has any more. */
	private final Set<String> gone = ConcurrentHashMap.newKeySet();

	public ClassPreloader(ArenaCacheManager cacheManager, ModpackFingerprint fingerprint, Logger logger) {
		this.cacheManager = cacheManager;
		this.fingerprint = fingerprint;
		this.logger = logger;
	}

	public void startAsync() {
		int cpus = Runtime.getRuntime().availableProcessors();
		if (cpus < MIN_CPUS || !this.started.compareAndSet(false, true)) {
			return;
		}
		ClassLoader loader = ClassPreloader.class.getClassLoader();
		startWorker("WarpThread-ClassPreload", loader, () -> {
			List<String> order = ClassOrderCache.read(this.cacheManager).orElse(List.of());
			this.previousOrder = order;
			// Without the index every class has to go through Mixin's lock and loading ahead only gets in the way.
			Optional<Predicate<String>> changedByMixin = LoaderTransformCache.mixinTargets();
			if (!order.isEmpty() && changedByMixin.isPresent()) {
				preload(order, changedByMixin.get(), loader, Clamp.of(cpus / 3, 2, 8));
			}
		});
	}

	private void preload(List<String> order, Predicate<String> changedByMixin, ClassLoader loader, int plainWorkers) {
		Set<String> cached = LoaderTransformCache.cachedClassNames();
		List<String> mixed = new ArrayList<>();
		List<String> plain = new ArrayList<>(order.size());
		for (String name : order) {
			// Classes served from Layer 5 bytecode cache do not touch Mixin's lock and load safely in parallel.
			boolean needsMixinLock = changedByMixin.test(name) && !cached.contains(name);
			(needsMixinLock ? mixed : plain).add(name);
		}
		long start = System.nanoTime();
		AtomicInteger running = new AtomicInteger(plainWorkers + 1);
		Runnable finished = () -> {
			if (running.decrementAndGet() == 0) {
				this.elapsedNanos.set(System.nanoTime() - start);
				this.logger.info("[WarpThread] {}", formatStats());
			}
		};
		AtomicInteger cursor = new AtomicInteger();
		for (int i = 0; i < plainWorkers; i++) {
			startWorker("WarpThread-ClassPreload-" + (i + 1), loader, () -> {
				loadAll(plain, cursor, loader);
				finished.run();
			});
		}
		if (Runtime.getRuntime().availableProcessors() >= MIN_CPUS_FOR_LINKING) {
			AtomicInteger linkCursor = new AtomicInteger();
			for (int i = 0; i < LINK_WORKERS; i++) {
				startWorker("WarpThread-ClassLink-" + (i + 1), loader, () -> linkAll(order, linkCursor, loader));
			}
		}
		loadAll(mixed, new AtomicInteger(), loader);
		finished.run();
	}

	private void loadAll(List<String> names, AtomicInteger cursor, ClassLoader loader) {
		int size = names.size();
		for (int start = cursor.getAndAdd(WORK_CHUNK); start < size && !this.stopped; start = cursor.getAndAdd(WORK_CHUNK)) {
			int end = Math.min(start + WORK_CHUNK, size);
			for (int i = start; i < end && !this.stopped; i++) {
				String name = names.get(i);
				try {
					Class.forName(name, false, loader);
					this.loadedCount.increment();
				} catch (ClassNotFoundException ignored) {
					this.gone.add(name);
					this.failedCount.increment();
				} catch (Error | RuntimeException ignored) {
					// Whoever really needs the class gets the same error again.
					this.failedCount.increment();
				}
				this.handled.add(name);
			}
		}
	}

	private void linkAll(List<String> names, AtomicInteger cursor, ClassLoader loader) {
		int size = names.size();
		for (int start = cursor.getAndAdd(WORK_CHUNK); start < size && !this.stopped; start = cursor.getAndAdd(WORK_CHUNK)) {
			int end = Math.min(start + WORK_CHUNK, size);
			for (int i = start; i < end; i++) {
				String name = names.get(i);
				while (!this.handled.contains(name) && !this.stopped) {
					LockSupport.parkNanos(LINK_WAIT_NANOS);
				}
				if (this.stopped) {
					return;
				}
				try {
					// Asking for the constructors links the class but does not initialize it.
					Class.forName(name, false, loader).getConstructors();
				} catch (ClassNotFoundException | Error | RuntimeException ignored) {
					// Whoever really needs the class gets the same error again.
				}
			}
		}
	}

	private static void startWorker(String name, ClassLoader loader, Runnable task) {
		Thread worker = new Thread(task, name);
		worker.setDaemon(true);
		worker.setPriority(Thread.NORM_PRIORITY - 1);
		worker.setContextClassLoader(loader);
		worker.start();
	}

	public void stop() {
		this.stopped = true;
	}

	/** Stops loading ahead and remembers what this start needed for the next one. */
	public void onBootReady() {
		stop();
		ClassLoadRecorder recorder = LoaderTransformCache.recorder();
		if (recorder == null || !this.started.get()) {
			return;
		}
		recorder.stop();
		Thread writer = new Thread(() -> {
			try {
				LoaderTransformCache.saveMixinClasses();
				List<String> order = recorder.updatedOrder(this.previousOrder, this.gone).orElse(null);
				if (order != null) {
					ClassOrderCache.write(this.cacheManager, this.fingerprint, order);
					this.logger.info("[WarpThread] Saved the load order of {} classes for the next start.", order.size());
				}
			} catch (Exception e) {
				this.logger.warn("[WarpThread] Could not save the class load order: {}", e.toString());
			}
		}, "WarpThread-ClassOrderWriter");
		writer.setDaemon(true);
		writer.setPriority(Thread.MIN_PRIORITY);
		writer.start();
	}

	public String formatStats() {
		return String.format(Locale.ROOT, "Layer 3 Class Preload  : %s, loaded=%d, failed=%d, elapsedMs=%.1f",
			this.previousOrder.isEmpty() ? "recording" : "listed=" + this.previousOrder.size(),
			this.loadedCount.sum(), this.failedCount.sum(), this.elapsedNanos.get() / 1_000_000.0);
	}
}
