package shroototem.warpthread.layer0;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * At startup the game writes one crash report and throws it away, so that everything a real one needs is loaded.
 * Most of that time goes into asking the operating system about the hardware. Only that part is put off here and
 * then done on another thread, once the game is finished with the report. Real crash reports are not affected.
 *
 * <p>On NeoForge clients, the whole practice report waits until the first screen is up. By then nearly everything it
 * needs is loaded anyway, so it is over in a moment. A crash before that writes a full report as well.
 */
public final class HardwareReportDelay {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_CPUS = 4;

	private static volatile Thread practising;
	private static Runnable delayed;
	private static Runnable postponed;

	private HardwareReportDelay() {
	}

	/** Keeps {@code practiceReport} for {@link #runPostponed}. */
	public static synchronized void postpone(Runnable practiceReport) {
		postponed = practiceReport;
	}

	/** Writes the postponed practice report, if there is one. Must be called on the game's main thread. */
	public static void runPostponed() {
		Runnable practiceReport;
		synchronized (HardwareReportDelay.class) {
			practiceReport = postponed;
			postponed = null;
		}
		if (practiceReport != null) {
			runPractice(practiceReport);
		}
	}

	/** Runs {@code practiceReport} on this thread, and what it put off on another one afterwards. */
	public static void runPractice(Runnable practiceReport) {
		if (Runtime.getRuntime().availableProcessors() < MIN_CPUS || practising != null) {
			practiceReport.run();
			return;
		}
		Runnable hardware;
		practising = Thread.currentThread();
		try {
			practiceReport.run();
		} finally {
			hardware = delayed;
			delayed = null;
			practising = null;
		}
		if (hardware != null) {
			start(hardware);
		}
	}

	/** Takes over {@code hardware} if this is the practice report. Otherwise the caller has to run it. */
	public static boolean delay(Runnable hardware) {
		if (practising != Thread.currentThread() || delayed != null) {
			return false;
		}
		delayed = hardware;
		return true;
	}

	private static void start(Runnable hardware) {
		Thread worker = new Thread(() -> {
			long start = System.nanoTime();
			try {
				hardware.run();
				LOGGER.info("[WarpThread] Checked the hardware for crash reports in the background ({} ms).",
					(System.nanoTime() - start) / 1_000_000L);
			} catch (RuntimeException | LinkageError e) {
				LOGGER.debug("[WarpThread] Could not check the hardware ahead", e);
			}
		}, "WarpThread-Hardware");
		worker.setDaemon(true);
		worker.setContextClassLoader(HardwareReportDelay.class.getClassLoader());
		worker.start();
	}
}
