package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;

public final class CrashWatchdog {
	public record RecoveryReport(
		boolean previousCrashDetected,
		LayerId crashedLayer,
		int consecutiveCrashes,
		boolean allOptimizationsDisabled
	) {
	}

	private final Path markerPath;
	private final Logger logger;
	private final AtomicBoolean completed = new AtomicBoolean(false);
	private volatile ModpackFingerprint currentFingerprint;
	private volatile int consecutiveCrashes = 0;
	private volatile LayerId lastRecordedLayer;

	public CrashWatchdog(Path cacheDir, Logger logger) {
		this.markerPath = cacheDir.toAbsolutePath().normalize().resolve(ArenaCacheManager.BOOT_MARKER_FILE);
		this.logger = logger;
	}

	public Path markerPath() {
		return this.markerPath;
	}

	public static LayerId highestActiveLayer(LayerState layerState) {
		LayerId[] values = LayerId.values();
		for (int i = values.length - 1; i >= 0; i--) {
			if (layerState.isEnabled(values[i])) {
				return values[i];
			}
		}
		return LayerId.LAYER_0_CORE;
	}

	public RecoveryReport beginBoot(
		LayerState layerState,
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint
	) {
		this.currentFingerprint = fingerprint;
		this.completed.set(false);
		this.lastRecordedLayer = null;

		boolean previousCrash = Files.exists(this.markerPath);
		LayerId crashedLayer = null;
		boolean allDisabled = false;

		if (previousCrash) {
			ParsedMarker previous = parseMarker(this.markerPath);
			if (!previous.fingerprintHex().isEmpty()
				&& fingerprint != null
				&& !previous.fingerprintHex().equals(fingerprint.toHex())) {
				cacheManager.invalidateAllDataCaches();
				this.consecutiveCrashes = 0;
				this.logger.info("[WarpThread] Previous incomplete boot was for a different modpack fingerprint; cleared stale caches and reset watchdog.");
				writeMarker(highestActiveLayer(layerState));
				return new RecoveryReport(false, null, 0, false);
			}
			crashedLayer = previous.activeLayer();
			this.consecutiveCrashes = previous.consecutiveCrashes() + 1;

			if (this.consecutiveCrashes >= 2) {
				allDisabled = true;
				cacheManager.invalidateAllDataCaches();
				String reason = "Crash Watchdog detected " + this.consecutiveCrashes
					+ " consecutive incomplete boots; bypassing all optimization layers";
				layerState.disableAllOptimizations(reason);
				this.logger.warn("[WarpThread] {}. Cache directory cleared for safe recovery.", reason);
			} else {
				cacheManager.invalidateLayerCaches(crashedLayer);
				String reason = "Crash Watchdog detected previous incomplete boot while "
					+ crashedLayer.displayName() + " was active; bypassing layer and invalidating its cache";
				layerState.disable(crashedLayer, reason);
				this.logger.warn("[WarpThread] {}.", reason);
			}
		} else {
			this.consecutiveCrashes = 0;
		}

		LayerId activeLayer = highestActiveLayer(layerState);
		writeMarker(activeLayer);
		return new RecoveryReport(previousCrash, crashedLayer, this.consecutiveCrashes, allDisabled);
	}

	public void recordActiveLayer(LayerId layer) {
		if (!this.completed.get() && layer != null && layer != this.lastRecordedLayer) {
			writeMarker(layer);
		}
	}

	public void markBootSucceeded() {
		if (this.completed.compareAndSet(false, true)) {
			try {
				Files.deleteIfExists(this.markerPath);
			} catch (IOException e) {
				this.logger.warn("[WarpThread] Failed to delete boot watchdog marker {}: {}", this.markerPath, e.getMessage());
			}
		}
	}

	private void writeMarker(LayerId activeLayer) {
		this.lastRecordedLayer = activeLayer;
		ModpackFingerprint fp = this.currentFingerprint;
		String content = "schema=" + BinaryHeader.CURRENT_SCHEMA_VERSION + "\n"
			+ "active_layer=" + activeLayer.name() + "\n"
			+ "timestamp_ms=" + System.currentTimeMillis() + "\n"
			+ "fingerprint=" + (fp == null ? "" : fp.toHex()) + "\n"
			+ "consecutive_crashes=" + this.consecutiveCrashes + "\n";
		try {
			AtomicFileIO.writeStringAtomically(this.markerPath, content);
		} catch (IOException e) {
			this.logger.warn("[WarpThread] Failed to write boot watchdog marker {}: {}", this.markerPath, e.getMessage());
		}
	}

	private static ParsedMarker parseMarker(Path path) {
		LayerId layer = LayerId.LAYER_1_VFS;
		int crashes = 1;
		String fingerprintHex = "";
		try {
			String text = Files.readString(path, StandardCharsets.UTF_8);
			Map<String, String> values = new HashMap<>();
			for (String rawLine : text.split("\\R")) {
				String line = rawLine.trim();
				if (line.isEmpty() || line.startsWith("#")) {
					continue;
				}
				int eq = line.indexOf('=');
				if (eq > 0 && eq < line.length() - 1) {
					values.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
				}
			}
			fingerprintHex = values.getOrDefault("fingerprint", "").trim();
			String rawLayer = values.get("active_layer");
			if (rawLayer != null) {
				try {
					LayerId parsed = LayerId.valueOf(rawLayer);
					layer = parsed == LayerId.LAYER_0_CORE ? LayerId.LAYER_1_VFS : parsed;
				} catch (IllegalArgumentException _) {
					layer = LayerId.LAYER_1_VFS;
				}
			}
			String rawCrashes = values.get("consecutive_crashes");
			if (rawCrashes != null) {
				try {
					int parsed = Integer.parseInt(rawCrashes);
					// A marker written during a clean attempt has consecutive_crashes=0 -> becomes 1 on next boot.
					crashes = Math.max(0, parsed);
				} catch (NumberFormatException _) {
					crashes = 0;
				}
			} else {
				crashes = 0;
			}
		} catch (IOException _) {
			return new ParsedMarker(LayerId.LAYER_1_VFS, 0, "");
		}
		return new ParsedMarker(layer, crashes, fingerprintHex);
	}

	private record ParsedMarker(LayerId activeLayer, int consecutiveCrashes, String fingerprintHex) {
	}
}
