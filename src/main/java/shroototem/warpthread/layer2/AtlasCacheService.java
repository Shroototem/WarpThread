package shroototem.warpthread.layer2;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class AtlasCacheService implements AutoCloseable {
	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint fingerprint;
	private final LayerState layerState;
	private final Logger logger;
	private final ExecutorService writerExecutor;
	private final AtomicBoolean closed = new AtomicBoolean(false);

	private final LongAdder cacheHits = new LongAdder();
	private final LongAdder cacheMisses = new LongAdder();
	private final LongAdder atlasesWritten = new LongAdder();
	private final LongAdder spritesRestored = new LongAdder();
	private final LongAdder overlayBypassed = new LongAdder();
	private final LongAdder restoreNanos = new LongAdder();
	private final LongAdder unihexHits = new LongAdder();
	private final LongAdder unihexMisses = new LongAdder();
	private final LongAdder unihexRestoreNanos = new LongAdder();

	public AtlasCacheService(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		LayerState layerState,
		Logger logger
	) {
		this.cacheManager = cacheManager;
		this.fingerprint = fingerprint;
		this.layerState = layerState;
		this.logger = logger;
		this.writerExecutor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "WarpThread-AtlasWriter");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
	}

	public boolean hasCacheFile(String atlasLocation) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return false;
		}
		return AtlasCacheCodec.exists(this.cacheManager, atlasLocation);
	}

	public Optional<AtlasCacheData.CachedAtlasData> tryRead(
		String atlasLocation,
		int requestedMipLevel,
		int maxTextureSize,
		long packListHash
	) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return Optional.empty();
		}
		Optional<AtlasCacheData.CachedAtlasData> result = AtlasCacheCodec.read(
			this.cacheManager,
			this.fingerprint,
			atlasLocation,
			requestedMipLevel,
			maxTextureSize,
			packListHash
		);
		if (result.isPresent()) {
			this.cacheHits.increment();
			this.spritesRestored.add(result.get().sprites().size());
		} else {
			this.cacheMisses.increment();
		}
		return result;
	}

	public void submitWrite(AtlasCacheData.CachedAtlasData data) {
		if (data == null || !this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return;
		}
		try {
			this.writerExecutor.execute(() -> {
				if (this.closed.get()) {
					return;
				}
				try {
					AtlasCacheCodec.write(this.cacheManager, this.fingerprint, data);
					this.atlasesWritten.increment();
				} catch (Throwable t) {
					this.logger.warn("[WarpThread] Failed to write atlas cache for {}: {}",
						data.atlasLocation(), t.getMessage());
				}
			});
		} catch (Throwable _) {
			// Executor already shut down.
		}
	}

	public void recordOverlayBypass() {
		this.overlayBypassed.increment();
	}

	public void recordRestoreNanos(long nanos) {
		if (nanos > 0L) {
			this.restoreNanos.add(nanos);
		}
	}

	public Optional<UnihexCacheCodec.CachedUnihexTable> tryReadUnihex(String key, long configHash) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return Optional.empty();
		}
		Optional<UnihexCacheCodec.CachedUnihexTable> result = UnihexCacheCodec.read(
			this.cacheManager, this.fingerprint, key, configHash
		);
		if (result.isPresent()) {
			this.unihexHits.increment();
		} else {
			this.unihexMisses.increment();
		}
		return result;
	}

	public void submitUnihexWrite(UnihexCacheCodec.CachedUnihexTable table) {
		if (table == null || !this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return;
		}
		try {
			this.writerExecutor.execute(() -> {
				if (this.closed.get()) {
					return;
				}
				try {
					UnihexCacheCodec.write(this.cacheManager, this.fingerprint, table);
				} catch (Throwable t) {
					this.logger.warn("[WarpThread] Failed to write unihex cache for {}: {}",
						table.key(), t.getMessage());
				}
			});
		} catch (Throwable _) {
			// Executor already shut down.
		}
	}

	public void recordUnihexRestoreNanos(long nanos) {
		if (nanos > 0L) {
			this.unihexRestoreNanos.add(nanos);
		}
	}

	public double restoreMillis() {
		return this.restoreNanos.sum() / 1_000_000.0;
	}

	public String formatStats(DeferredDfuController dfu) {
		StringBuilder sb = new StringBuilder(192);
		sb.append("Layer 2 Atlas Stats    : hits=").append(this.cacheHits.sum())
			.append(", misses=").append(this.cacheMisses.sum())
			.append(", written=").append(this.atlasesWritten.sum())
			.append(", spritesRestored=").append(this.spritesRestored.sum())
			.append(String.format(java.util.Locale.ROOT, ", restoreCpuMs=%.1f", restoreMillis()))
			.append(", unihexHits=").append(this.unihexHits.sum())
			.append(String.format(java.util.Locale.ROOT, ", unihexMs=%.1f", this.unihexRestoreNanos.sum() / 1_000_000.0))
			.append(", dfuDeferred=").append(dfu != null && dfu.wasDeferred());
		if (dfu != null && dfu.warmupMillis() >= 0.0) {
			sb.append(String.format(java.util.Locale.ROOT, ", dfuWarmupMs=%.1f", dfu.warmupMillis()));
		}
		sb.append(", overlayTrim=").append(this.overlayBypassed.sum() > 0);
		return sb.toString();
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		this.writerExecutor.shutdown();
		try {
			if (!this.writerExecutor.awaitTermination(3L, TimeUnit.SECONDS)) {
				this.writerExecutor.shutdownNow();
			}
		} catch (InterruptedException _) {
			this.writerExecutor.shutdownNow();
			Thread.currentThread().interrupt();
		}
	}
}
