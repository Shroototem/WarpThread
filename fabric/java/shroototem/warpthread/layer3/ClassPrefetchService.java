package shroototem.warpthread.layer3;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class ClassPrefetchService implements AutoCloseable {
	public static final int MAX_RECORDED_CLASSES = 150_000;
	/** Fewer new classes than this are not worth rewriting the list for. */
	private static final int WORTHWHILE_CHANGE = 200;
	private static final int MIN_CPUS_FOR_LINKING = 8;
	private static final int LINK_WORKERS = 2;
	private static final long LINK_WAIT_NANOS = 200_000L;

	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint fingerprint;
	private final LayerState layerState;
	private final Logger logger;
	private final int workerThreads;

	private final AtomicBoolean recording = new AtomicBoolean(true);
	private final AtomicBoolean cancelled = new AtomicBoolean(false);
	private final AtomicBoolean flushed = new AtomicBoolean(false);
	private final AtomicBoolean prefetchStarted = new AtomicBoolean(false);
	private volatile Set<String> excludedPackages = Set.of();
	private volatile Set<String> excludedClasses = Set.of();
	private final Set<String> seen = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<String> recordedOrder = new ConcurrentLinkedQueue<>();
	private final AtomicInteger recordedCount = new AtomicInteger(0);
	private final List<Thread> workers = new ArrayList<>();
	/** The listed classes that are loaded, or could not be. */
	private final Set<String> handled = ConcurrentHashMap.newKeySet();
	/** The listed classes that no installed mod has any more. */
	private final Set<String> gone = ConcurrentHashMap.newKeySet();

	private final LongAdder prefetchedCount = new LongAdder();
	private final LongAdder failedCount = new LongAdder();
	private final List<String> cachedClassOrder;

	private ClassPrefetchService(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		LayerState layerState,
		Logger logger,
		int workerThreads,
		List<String> cachedClassOrder
	) {
		this.cacheManager = cacheManager;
		this.fingerprint = fingerprint;
		this.layerState = layerState;
		this.logger = logger;
		this.workerThreads = workerThreads;
		this.cachedClassOrder = cachedClassOrder;
	}

	public static ClassPrefetchService initialize(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		LayerState layerState,
		Logger logger
	) {
		if (!layerState.isEnabled(LayerId.LAYER_3_PREFETCH)) {
			return null;
		}
		ClassPrefetchGuard.GuardResult guard = ClassPrefetchGuard.evaluateCurrentJvm();
		if (!guard.allowed()) {
			layerState.disable(LayerId.LAYER_3_PREFETCH, guard.disableReason());
			logger.info("[WarpThread] Layer 3 Class Prefetch auto-disabled: {}", guard.disableReason());
			return null;
		}
		Optional<List<String>> cached = ClassOrderCache.read(cacheManager);
		return new ClassPrefetchService(
			cacheManager,
			fingerprint,
			layerState,
			logger,
			guard.workerThreads(),
			cached.orElse(null)
		);
	}

	public boolean isRecording() {
		return this.recording.get();
	}

	public boolean hasCachedOrder() {
		return this.cachedClassOrder != null;
	}

	public int workerThreads() {
		return this.workerThreads;
	}

	public long prefetchedCount() {
		return this.prefetchedCount.sum();
	}

	public long failedCount() {
		return this.failedCount.sum();
	}

	public int recordedCount() {
		return this.recordedCount.get();
	}

	public void setExclusions(Set<String> excludedPackages, Set<String> excludedClasses) {
		if (excludedPackages == null || excludedPackages.isEmpty()) {
			this.excludedPackages = Set.of();
		} else {
			Set<String> normalizedPkgs = new java.util.HashSet<>(excludedPackages.size());
			for (String pkg : excludedPackages) {
				if (pkg == null || pkg.isBlank()) {
					continue;
				}
				String dot = pkg.replace('/', '.');
				while (dot.endsWith(".")) {
					dot = dot.substring(0, dot.length() - 1);
				}
				if (!dot.isEmpty()) {
					normalizedPkgs.add(dot);
				}
			}
			this.excludedPackages = Set.copyOf(normalizedPkgs);
		}
		if (excludedClasses == null || excludedClasses.isEmpty()) {
			this.excludedClasses = Set.of();
		} else {
			Set<String> normalizedClasses = new java.util.HashSet<>(excludedClasses.size());
			for (String cls : excludedClasses) {
				if (cls == null || cls.isBlank()) {
					continue;
				}
				normalizedClasses.add(cls.replace('/', '.'));
			}
			this.excludedClasses = Set.copyOf(normalizedClasses);
		}
	}

	private boolean isAllowedForPrefetch(String className) {
		if (!ClassOrderCache.isEligibleForPrefetch(className)) {
			return false;
		}
		if (this.excludedClasses.contains(className)) {
			return false;
		}
		if (this.excludedPackages.isEmpty()) {
			return true;
		}
		int dot = className.lastIndexOf('.');
		while (dot > 0) {
			if (this.excludedPackages.contains(className.substring(0, dot))) {
				return false;
			}
			dot = className.lastIndexOf('.', dot - 1);
		}
		return true;
	}

	public void recordLoadedClass(String className) {
		if (!this.recording.get() || this.recordedCount.get() >= MAX_RECORDED_CLASSES) {
			return;
		}
		if (!isAllowedForPrefetch(className)) {
			return;
		}
		if (this.seen.add(className) && this.recordedCount.incrementAndGet() <= MAX_RECORDED_CLASSES) {
			this.recordedOrder.add(className);
		}
	}

	public void startPrefetch(ClassLoader targetClassLoader) {
		if (this.cachedClassOrder == null || this.cachedClassOrder.isEmpty() || targetClassLoader == null) {
			return;
		}
		if (!this.layerState.isEnabled(LayerId.LAYER_3_PREFETCH) || this.cancelled.get()) {
			return;
		}
		if (!this.prefetchStarted.compareAndSet(false, true)) {
			return;
		}
		prefetchListAsync(this.cachedClassOrder, targetClassLoader, this.workerThreads);
	}

	private void prefetchListAsync(List<String> classes, ClassLoader targetClassLoader, int threadCount) {
		AtomicInteger cursor = new AtomicInteger(0);
		int size = classes.size();
		int lead = size > 64 ? Math.min(48, size / 8) : 0;
		synchronized (this.workers) {
			for (int i = 0; i < threadCount; i++) {
				Thread worker = new Thread(() -> {
					while (!this.cancelled.get()) {
						int step = cursor.getAndIncrement();
						if (step >= size) {
							break;
						}
						int idx = (lead + step) % size;
						String name = classes.get(idx);
						if (!isAllowedForPrefetch(name)) {
							this.handled.add(name);
							continue;
						}
						try {
							// initialize=false strictly avoids executing <clinit> on background threads.
							Class.forName(name, false, targetClassLoader);
							this.prefetchedCount.increment();
						} catch (ClassNotFoundException ignored) {
							this.gone.add(name);
							this.failedCount.increment();
						} catch (Throwable ignored) {
							// Whoever really needs the class gets the same error again.
							this.failedCount.increment();
						}
						this.handled.add(name);
					}
				}, "WarpThread-Prefetch-" + (i + 1));
				worker.setDaemon(true);
				worker.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
				this.workers.add(worker);
				worker.start();
			}
			if (Runtime.getRuntime().availableProcessors() >= MIN_CPUS_FOR_LINKING) {
				AtomicInteger linkCursor = new AtomicInteger(0);
				for (int i = 0; i < LINK_WORKERS; i++) {
					Thread worker = new Thread(() -> linkAll(classes, linkCursor, targetClassLoader), "WarpThread-ClassLink-" + (i + 1));
					worker.setDaemon(true);
					worker.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
					this.workers.add(worker);
					worker.start();
				}
			}
		}
	}

	/** Java also has to check every class before its first use. This does it for the loaded ones, in the same order. */
	private void linkAll(List<String> classes, AtomicInteger cursor, ClassLoader targetClassLoader) {
		for (int i = cursor.getAndIncrement(); i < classes.size(); i = cursor.getAndIncrement()) {
			String name = classes.get(i);
			while (!this.handled.contains(name) && !this.cancelled.get()) {
				LockSupport.parkNanos(LINK_WAIT_NANOS);
			}
			if (this.cancelled.get()) {
				return;
			}
			if (this.gone.contains(name) || !isAllowedForPrefetch(name)) {
				continue;
			}
			try {
				// Asking for the constructors links the class but does not initialize it.
				Class.forName(name, false, targetClassLoader).getConstructors();
			} catch (Throwable ignored) {
				// Whoever really needs the class gets the same error again.
			}
		}
	}

	/**
	 * Merges what this start loaded into the list of an earlier one.
	 *
	 * @param gone classes of the earlier list that do not exist any more
	 * @return the new list, or empty if the old one is still good
	 */
	static Optional<List<String>> updatedOrder(Collection<String> previous, Collection<String> gone, Collection<String> loaded) {
		Set<String> merged = new LinkedHashSet<>(previous);
		boolean shorter = merged.removeAll(gone);
		int before = merged.size();
		merged.addAll(loaded);
		int added = merged.size() - before;
		if (!shorter && (added == 0 || !previous.isEmpty() && added < WORTHWHILE_CHANGE)) {
			return Optional.empty();
		}
		return Optional.of(new ArrayList<>(merged));
	}

	public static PrefetchOutcome prefetchForTest(List<String> classes, ClassLoader targetClassLoader, int threadCount) {
		AtomicInteger cursor = new AtomicInteger(0);
		LongAdder loaded = new LongAdder();
		LongAdder failed = new LongAdder();
		int size = classes.size();
		int count = Math.max(1, threadCount);
		List<Thread> threads = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			Thread t = new Thread(() -> {
				while (true) {
					int idx = cursor.getAndIncrement();
					if (idx >= size) {
						break;
					}
					try {
						Class.forName(classes.get(idx), false, targetClassLoader);
						loaded.increment();
					} catch (Throwable ignored) {
						failed.increment();
					}
				}
			}, "WarpThread-PrefetchTest-" + (i + 1));
			t.setDaemon(true);
			threads.add(t);
			t.start();
		}
		for (Thread t : threads) {
			try {
				t.join(5_000L);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return new PrefetchOutcome(loaded.sum(), failed.sum());
	}

	public void onBootReady() {
		this.cancelled.set(true);
		if (this.recording.compareAndSet(true, false) && this.flushed.compareAndSet(false, true)) {
			Thread writer = new Thread(() -> {
				try {
					List<String> snapshot = updatedOrder(
						this.cachedClassOrder == null ? List.of() : this.cachedClassOrder, this.gone, this.recordedOrder
					).orElse(null);
					if (snapshot == null) {
						return;
					}
					ClassOrderCache.write(this.cacheManager, this.fingerprint, snapshot);
					this.logger.info("[WarpThread] Layer 3 saved class_order.bin ({} classes).", snapshot.size());
				} catch (Throwable t) {
					this.logger.warn("[WarpThread] Failed to save class_order.bin: {}", t.getMessage());
				}
			}, "WarpThread-ClassOrderWriter");
			writer.setDaemon(true);
			writer.setPriority(Thread.MIN_PRIORITY);
			writer.start();
		}
	}

	public String formatStats() {
		String mode = this.cachedClassOrder != null ? "prefetch" : "record";
		return "Layer 3 Prefetch Stats : mode=" + mode
			+ ", workers=" + this.workerThreads
			+ ", prefetched=" + this.prefetchedCount.sum()
			+ ", failed=" + this.failedCount.sum()
			+ ", recorded=" + this.recordedCount.get();
	}

	@Override
	public void close() {
		this.cancelled.set(true);
		this.recording.set(false);
		synchronized (this.workers) {
			for (Thread worker : this.workers) {
				worker.interrupt();
			}
			this.workers.clear();
		}
	}

	public record PrefetchOutcome(long loaded, long failed) {
	}
}
