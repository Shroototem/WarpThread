package shroototem.warpthread.layer0;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public final class StartupProfiler {
	private final ConcurrentHashMap<StartupPhase, PhaseRecord> records = new ConcurrentHashMap<>();
	private final ConcurrentHashMap<StartupPhase, Double> directMillis = new ConcurrentHashMap<>();
	private final AtomicBoolean summaryLogged = new AtomicBoolean(false);

	public void beginPhase(StartupPhase phase) {
		PhaseRecord record = this.records.computeIfAbsent(phase, ignored -> new PhaseRecord());
		record.begin(System.nanoTime(), false);
	}

	public void beginPhaseOnce(StartupPhase phase) {
		PhaseRecord record = this.records.computeIfAbsent(phase, ignored -> new PhaseRecord());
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
		if (extraStats != null && !extraStats.isBlank()) {
			sb.append("--------------------------------------------------------------------------------\n");
			sb.append("  ").append(extraStats).append('\n');
		}
		sb.append("================================================================================");
		return sb.toString();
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
