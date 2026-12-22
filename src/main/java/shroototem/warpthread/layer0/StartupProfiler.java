package shroototem.warpthread.layer0;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;

public final class StartupProfiler {
	public record ReloadListenerTiming(String name, double prepareMs, double applyMs, double totalMs) {
	}

	private static final int MAX_LISTENER_RECORDS = 256;
	private static final int TOP_SLOWEST_LISTENERS = 8;

	private final ConcurrentHashMap<StartupPhase, PhaseRecord> records = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<StartupPhase, Double> directMillis = new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<ReloadListenerTiming> reloadListeners = new ConcurrentLinkedQueue<>();
	private final AtomicInteger listenerCount = new AtomicInteger(0);
	private final AtomicBoolean summaryLogged = new AtomicBoolean(false);

	public void beginPhase(StartupPhase phase) {
		PhaseRecord record = this.records.computeIfAbsent(phase, _ -> new PhaseRecord());
		record.begin(System.nanoTime(), false);
	}

	public void beginPhaseOnce(StartupPhase phase) {
		PhaseRecord record = this.records.computeIfAbsent(phase, _ -> new PhaseRecord());
		record.begin(System.nanoTime(), true);
	}

	public void endPhase(StartupPhase phase) {
		PhaseRecord record = this.records.get(phase);
		if (record != null) {
			record.end(System.nanoTime(), false);
		}
	}

	public void endPhaseOnce(StartupPhase phase) {
		PhaseRecord record = this.records.get(phase);
		if (record != null) {
			record.end(System.nanoTime(), true);
		}
	}

	public void recordDurationMillis(StartupPhase phase, double millis) {
		if (phase != null && Double.isFinite(millis) && millis >= 0.0) {
			this.directMillis.put(phase, millis);
		}
	}

	public void recordReloadListener(String name, double prepareMs, double applyMs, double totalMs) {
		if (this.listenerCount.incrementAndGet() > MAX_LISTENER_RECORDS) {
			return;
		}
		String safeName = (name == null || name.isBlank()) ? "unknown" : name;
		this.reloadListeners.add(new ReloadListenerTiming(
			safeName,
			Math.max(0.0, prepareMs),
			Math.max(0.0, applyMs),
			Math.max(0.0, totalMs)
		));
	}

	public List<ReloadListenerTiming> topReloadListeners(int limit) {
		List<ReloadListenerTiming> copy = new ArrayList<>(this.reloadListeners);
		copy.sort((a, b) -> {
			double workA = a.prepareMs() + a.applyMs();
			double workB = b.prepareMs() + b.applyMs();
			int cmp = Double.compare(workB, workA);
			return cmp != 0 ? cmp : Double.compare(b.totalMs(), a.totalMs());
		});
		if (copy.size() > limit) {
			return copy.subList(0, limit);
		}
		return copy;
	}

	public double getDurationMillis(StartupPhase phase) {
		Double direct = this.directMillis.get(phase);
		if (direct != null) {
			return direct;
		}
		PhaseRecord record = this.records.get(phase);
		if (record == null) {
			return -1.0;
		}
		long nanos = record.durationNanos();
		return nanos < 0L ? -1.0 : nanos / 1_000_000.0;
	}

	public boolean isCompleted(StartupPhase phase) {
		if (this.directMillis.containsKey(phase)) {
			return true;
		}
		PhaseRecord record = this.records.get(phase);
		return record != null && record.isCompleted();
	}

	public String formatSummary(String extraStats) {
		return formatSummary(null, extraStats);
	}

	public String formatSummary(String banner, String extraStats) {
		StringBuilder sb = new StringBuilder(1024);
		sb.append("================================================================================\n");
		sb.append("WarpThread Startup Profile\n");
		if (banner != null && !banner.isBlank()) {
			for (String line : banner.split("\\R")) {
				sb.append("  ").append(line).append('\n');
			}
		}
		sb.append("--------------------------------------------------------------------------------\n");
		for (StartupPhase phase : StartupPhase.values()) {
			double ms = getDurationMillis(phase);
			if (ms >= 0.0) {
				sb.append(String.format(Locale.ROOT, "  %-28s : %8.2f ms%s%n",
					phase.displayName(),
					ms,
					isCompleted(phase) ? "" : " (in progress)"));
			}
		}
		List<ReloadListenerTiming> slowest = topReloadListeners(TOP_SLOWEST_LISTENERS);
		if (!slowest.isEmpty()) {
			sb.append("--------------------------------------------------------------------------------\n");
			sb.append("  Top Slowest Reload Listeners (by active work):\n");
			for (ReloadListenerTiming t : slowest) {
				String shortName = shortenListenerName(t.name());
				double workMs = t.prepareMs() + t.applyMs();
				double waitMs = Math.max(0.0, t.totalMs() - workMs);
				sb.append(String.format(
					Locale.ROOT,
					"    %-34s : work %6.1f ms (prep %6.1f, apply %5.1f | wait %6.1f)%n",
					shortName, workMs, t.prepareMs(), t.applyMs(), waitMs
				));
			}
		}
		if (extraStats != null && !extraStats.isBlank()) {
			sb.append("--------------------------------------------------------------------------------\n");
			sb.append("  ").append(extraStats).append('\n');
		}
		sb.append("================================================================================");
		return sb.toString();
	}

	private static String shortenListenerName(String name) {
		if (name.length() <= 34) {
			return name;
		}
		int lastDot = name.lastIndexOf('.');
		if (lastDot >= 0 && lastDot + 1 < name.length()) {
			String simple = name.substring(lastDot + 1);
			if (simple.length() <= 34) {
				return simple;
			}
			return simple.substring(0, 31) + "...";
		}
		return name.substring(0, 31) + "...";
	}

	public void logSummary(Logger logger, String extraStats) {
		logSummary(logger, null, extraStats);
	}

	public void logSummary(Logger logger, String banner, String extraStats) {
		if (this.summaryLogged.compareAndSet(false, true)) {
			logger.info("\n{}", formatSummary(banner, extraStats));
		}
	}

	private static final class PhaseRecord {
		private final AtomicBoolean startedOnce = new AtomicBoolean(false);
		private final AtomicBoolean completed = new AtomicBoolean(false);
		private volatile long activeStartNanos = -1L;
		private volatile long accumulatedNanos = 0L;
		private volatile long firstStartNanos = -1L;
		private volatile long lastEndNanos = -1L;

		synchronized void begin(long now, boolean once) {
			if (once && !this.startedOnce.compareAndSet(false, true)) {
				return;
			}
			this.startedOnce.set(true);
			if (this.firstStartNanos < 0L) {
				this.firstStartNanos = now;
			}
			this.activeStartNanos = now;
		}

		synchronized void end(long now, boolean once) {
			if (once && this.completed.get()) {
				return;
			}
			if (this.activeStartNanos >= 0L) {
				long delta = Math.max(0L, now - this.activeStartNanos);
				this.accumulatedNanos += delta;
				this.activeStartNanos = -1L;
				this.lastEndNanos = now;
				this.completed.set(true);
			}
		}

		synchronized long durationNanos() {
			if (this.firstStartNanos < 0L) {
				return -1L;
			}
			if (this.activeStartNanos >= 0L) {
				return this.accumulatedNanos + Math.max(0L, System.nanoTime() - this.activeStartNanos);
			}
			if (this.lastEndNanos >= 0L) {
				return this.accumulatedNanos;
			}
			return -1L;
		}

		boolean isCompleted() {
			return this.completed.get();
		}
	}
}
