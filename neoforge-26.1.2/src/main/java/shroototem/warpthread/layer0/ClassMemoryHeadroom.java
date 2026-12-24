package shroototem.warpthread.layer0;

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps Java from stopping the whole game over and over while hundreds of mods load their classes.
 *
 * <p>Java has a limit for the memory that classes take up. When it is reached, Java looks for unused classes in
 * the background and then raises the limit. Until that is done, every bit of additional class memory needs a
 * stop of all threads, which adds up to more than a thousand stops with a big mod pack. This asks for the same
 * check a little earlier, so that the limit goes up before anything reaches it.
 *
 * <p>It only uses the settings that Java offers for changes at run time, leaves them alone if the user has set
 * them, and puts them back once the game has started.
 */
public final class ClassMemoryHeadroom {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final String INTERVAL = "G1PeriodicGCInterval";
	private static final String MAX_LOAD = "G1PeriodicGCSystemLoadThreshold";
	private static final String CHECK_MILLIS = "20";
	/** Java skips its regular check while the computer is busier than this, so this means never. */
	private static final String NEVER = "0.000001";
	private static final String ALWAYS = "0.0";
	private static final long POLL_MILLIS = 10L;
	private static final int MIN_CPUS = 4;
	private static final AtomicBoolean STARTED = new AtomicBoolean(false);

	private static volatile boolean stopped;

	private ClassMemoryHeadroom() {
	}

	public static void start() {
		if (Runtime.getRuntime().availableProcessors() < MIN_CPUS || !STARTED.compareAndSet(false, true)) {
			return;
		}
		Thread watcher = new Thread(() -> {
			try {
				watch();
			} catch (RuntimeException | LinkageError | InterruptedException e) {
				LOGGER.debug("[WarpThread] Class memory is left to Java", e);
			}
		}, "WarpThread-ClassMemory");
		watcher.setDaemon(true);
		watcher.setPriority(Thread.MAX_PRIORITY);
		watcher.start();
	}

	/** Puts Java's settings back. */
	public static void stop() {
		stopped = true;
	}

	private static void watch() throws InterruptedException {
		GarbageCollectorMXBean background = collector("G1 Concurrent GC");
		MemoryPoolMXBean classes = pool("Metaspace");
		HotSpotDiagnosticMXBean java = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
		if (background == null || classes == null || java == null || !untouched(java, INTERVAL) || !untouched(java, MAX_LOAD)) {
			return;
		}
		long firstLimit = Long.parseLong(java.getVMOption("MetaspaceSize").getValue());
		long freePercent = Long.parseLong(java.getVMOption("MinMetaspaceFreeRatio").getValue());
		String oldInterval = java.getVMOption(INTERVAL).getValue();
		String oldLoad = java.getVMOption(MAX_LOAD).getValue();
		int early = 0;
		try {
			java.setVMOption(MAX_LOAD, NEVER);
			java.setVMOption(INTERVAL, CHECK_MILLIS);
			Limit limit = new Limit(firstLimit, freePercent);
			long checks = background.getCollectionCount();
			boolean asked = false;
			while (!stopped) {
				long used = classes.getUsage().getCommitted();
				long checksNow = background.getCollectionCount();
				if (checksNow != checks) {
					checks = checksNow;
					limit.raised(used);
					if (asked) {
						java.setVMOption(MAX_LOAD, NEVER);
						asked = false;
					}
				} else if (!asked && limit.isNear(used)) {
					java.setVMOption(MAX_LOAD, ALWAYS);
					asked = true;
					early++;
				}
				Thread.sleep(POLL_MILLIS);
			}
		} finally {
			java.setVMOption(INTERVAL, oldInterval);
			java.setVMOption(MAX_LOAD, oldLoad);
		}
		LOGGER.info("[WarpThread] Raised Java's class memory limit ahead of time, {} times.", early);
	}

	private static boolean untouched(HotSpotDiagnosticMXBean java, String option) {
		VMOption current = java.getVMOption(option);
		return current.isWriteable() && current.getOrigin() == VMOption.Origin.DEFAULT;
	}

	private static GarbageCollectorMXBean collector(String name) {
		for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
			if (bean.getName().equals(name)) {
				return bean;
			}
		}
		return null;
	}

	private static MemoryPoolMXBean pool(String name) {
		for (MemoryPoolMXBean bean : ManagementFactory.getMemoryPoolMXBeans()) {
			if (bean.getName().equals(name)) {
				return bean;
			}
		}
		return null;
	}

	/** What Java's limit must be, going by how it sets it: so that a certain share is free after each check. */
	static final class Limit {
		private static final double NEAR = 0.85;

		private final long lowest;
		private final double growth;
		private long atLastCheck;
		private long limit;

		Limit(long lowest, long freePercent) {
			this.lowest = lowest;
			this.growth = 100.0 / (100.0 - Math.clamp(freePercent, 1L, 90L));
			this.limit = lowest;
		}

		void raised(long used) {
			this.atLastCheck = used;
			this.limit = Math.max(Math.max(this.lowest, this.limit), (long) (used * this.growth));
		}

		/** Early enough for the check to finish, and not earlier, because every check stops the game a few times. */
		boolean isNear(long used) {
			return used >= this.limit * NEAR && used >= this.atLastCheck * 1.1;
		}
	}
}
