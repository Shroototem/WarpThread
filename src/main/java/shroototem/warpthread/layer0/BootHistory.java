package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class BootHistory {
	public record RecordResult(
		int launchCount,
		double coldBootMs,
		double coldJvmWallMs,
		double previousBootMs,
		double previousJvmWallMs,
		double bestBootMs,
		double bestJvmWallMs,
		double currentBootMs,
		double currentJvmWallMs
	) {
		public String formatBanner() {
			if (this.launchCount <= 1 || this.coldBootMs <= 0.0) {
				return "Launch #1 (Cold Baseline - caches populated for next launch)";
			}
			StringBuilder sb = new StringBuilder(256);
			sb.append(String.format(Locale.ROOT, "Launch #%d (Warm Cache)", this.launchCount));

			double coldDeltaMs = this.currentBootMs - this.coldBootMs;
			double coldPct = (coldDeltaMs / this.coldBootMs) * 100.0;
			sb.append(String.format(Locale.ROOT, "%n  vs Cold Launch #1 : %+.2f s (%+.1f%%) [WarpThread]",
				coldDeltaMs / 1000.0, coldPct));
			if (this.coldJvmWallMs > 0.0 && this.currentJvmWallMs > 0.0) {
				double wallDeltaMs = this.currentJvmWallMs - this.coldJvmWallMs;
				double wallPct = (wallDeltaMs / this.coldJvmWallMs) * 100.0;
				sb.append(String.format(Locale.ROOT, " | %+.2f s (%+.1f%%) [JVM Wall]",
					wallDeltaMs / 1000.0, wallPct));
			}

			if (this.previousBootMs > 0.0) {
				double prevDeltaMs = this.currentBootMs - this.previousBootMs;
				sb.append(String.format(Locale.ROOT, "%n  vs Previous Launch: %+.2f s [WarpThread] | Best: %.2f s",
					prevDeltaMs / 1000.0, this.bestBootMs / 1000.0));
			}
			return sb.toString();
		}
	}

	private BootHistory() {
	}

	public static RecordResult recordAndSave(Path file, double currentBootMs, double currentJvmWallMs) {
		int launchCount = 0;
		double coldBootMs = -1.0;
		double coldJvmWallMs = -1.0;
		double prevBootMs = -1.0;
		double prevJvmWallMs = -1.0;
		double bestBootMs = -1.0;
		double bestJvmWallMs = -1.0;

		if (Files.isRegularFile(file)) {
			try {
				String content = Files.readString(file, StandardCharsets.UTF_8);
				for (String line : content.split("\\R")) {
					int eq = line.indexOf('=');
					if (eq <= 0) {
						continue;
					}
					String key = line.substring(0, eq).trim();
					String val = line.substring(eq + 1).trim();
					switch (key) {
						case "launchCount" -> launchCount = parseIntSafe(val, 0);
						case "coldBootMs" -> coldBootMs = parseDoubleSafe(val, -1.0);
						case "coldJvmWallMs" -> coldJvmWallMs = parseDoubleSafe(val, -1.0);
						case "lastBootMs" -> prevBootMs = parseDoubleSafe(val, -1.0);
						case "lastJvmWallMs" -> prevJvmWallMs = parseDoubleSafe(val, -1.0);
						case "bestBootMs" -> bestBootMs = parseDoubleSafe(val, -1.0);
						case "bestJvmWallMs" -> bestJvmWallMs = parseDoubleSafe(val, -1.0);
						default -> {
						}
					}
				}
			} catch (IOException ignored) {
				// Start fresh if unreadable.
				launchCount = 0;
				coldBootMs = -1.0;
				coldJvmWallMs = -1.0;
				prevBootMs = -1.0;
				prevJvmWallMs = -1.0;
				bestBootMs = -1.0;
				bestJvmWallMs = -1.0;
			}
		}

		launchCount = Math.max(0, launchCount) + 1;
		if (launchCount == 1 || coldBootMs <= 0.0) {
			coldBootMs = currentBootMs;
			coldJvmWallMs = currentJvmWallMs;
		}
		if (bestBootMs <= 0.0 || (currentBootMs > 0.0 && currentBootMs < bestBootMs)) {
			bestBootMs = currentBootMs;
		}
		if (bestJvmWallMs <= 0.0 || (currentJvmWallMs > 0.0 && currentJvmWallMs < bestJvmWallMs)) {
			bestJvmWallMs = currentJvmWallMs;
		}

		String serialized = String.format(
			Locale.ROOT,
			"launchCount=%d%ncoldBootMs=%.2f%ncoldJvmWallMs=%.2f%nlastBootMs=%.2f%nlastJvmWallMs=%.2f%nbestBootMs=%.2f%nbestJvmWallMs=%.2f%n",
			launchCount,
			coldBootMs,
			coldJvmWallMs,
			currentBootMs,
			currentJvmWallMs,
			bestBootMs,
			bestJvmWallMs
		);
		try {
			AtomicFileIO.writeBytesAtomically(file, serialized.getBytes(StandardCharsets.UTF_8));
		} catch (IOException ignored) {
			// Best-effort diagnostic history; never fail startup.
		}

		return new RecordResult(
			launchCount,
			coldBootMs,
			coldJvmWallMs,
			prevBootMs,
			prevJvmWallMs,
			bestBootMs,
			bestJvmWallMs,
			currentBootMs,
			currentJvmWallMs
		);
	}

	private static int parseIntSafe(String raw, int fallback) {
		try {
			return Integer.parseInt(raw);
		} catch (NumberFormatException ignored) {
			return fallback;
		}
	}

	private static double parseDoubleSafe(String raw, double fallback) {
		try {
			double v = Double.parseDouble(raw);
			return Double.isFinite(v) ? v : fallback;
		} catch (NumberFormatException ignored) {
			return fallback;
		}
	}
}
