package shroototem.warpthread.layer2;

import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
	private final Layer2Preloader preloader;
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
	private final LongAdder fastStitches = new LongAdder();
	private final LongAdder fastStitchedSprites = new LongAdder();
	private final LongAdder fastStitchNanos = new LongAdder();
	private final LongAdder fastUploads = new LongAdder();
	private final LongAdder fastUploadedSprites = new LongAdder();
	private final LongAdder fastUploadNanos = new LongAdder();
	private final LongAdder spriteBankHits = new LongAdder();
	private final LongAdder spriteBankNanos = new LongAdder();
	private final LongAdder spriteBanksWritten = new LongAdder();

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
		AtomicInteger threadId = new AtomicInteger(1);
		this.writerExecutor = Executors.newFixedThreadPool(2, r -> {
			Thread t = new Thread(r, "WarpThread-AtlasWriter-" + threadId.getAndIncrement());
			t.setDaemon(true);
			t.setPriority(Thread.NORM_PRIORITY - 1);
			return t;
		});
		this.preloader = new Layer2Preloader(cacheManager, fingerprint, logger);
	}

	public void startPreloadAsync() {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return;
		}
		this.preloader.startAsync();
	}

	public Optional<SpriteBankCache.PreloadedBank> takePreloadedSpriteBank(String atlasLocation, long packListHash) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return Optional.empty();
		}
		return this.preloader.takePreloadedSpriteBank(atlasLocation, packListHash);
	}

	public void clearPreloaded() {
		this.preloader.clearUnused();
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
		Optional<AtlasCacheData.CachedAtlasData> preloaded =
			this.preloader.takePreloadedAtlas(atlasLocation, requestedMipLevel, maxTextureSize, packListHash);
		if (preloaded.isPresent()) {
			this.cacheHits.increment();
			this.spritesRestored.add(preloaded.get().sprites().size());
			return preloaded;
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
		Optional<UnihexCacheCodec.CachedUnihexTable> preloaded =
			this.preloader.takePreloadedUnihex(key, configHash);
		if (preloaded.isPresent()) {
			this.unihexHits.increment();
			return preloaded;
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

	public void recordFastStitch(long nanos, int spriteCount) {
		this.fastStitches.increment();
		if (spriteCount > 0) {
			this.fastStitchedSprites.add(spriteCount);
		}
		if (nanos > 0L) {
			this.fastStitchNanos.add(nanos);
		}
	}

	public void recordFastUpload(long nanos, int spriteCount) {
		this.fastUploads.increment();
		if (spriteCount > 0) {
			this.fastUploadedSprites.add(spriteCount);
		}
		if (nanos > 0L) {
			this.fastUploadNanos.add(nanos);
		}
	}

	public boolean hasSpriteBankFile(String atlasLocation) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return false;
		}
		return SpriteBankCache.exists(this.cacheManager, atlasLocation);
	}

	public Optional<SpriteBankCache.Reader> openSpriteBank(String atlasLocation, long packListHash) {
		if (!this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return Optional.empty();
		}
		return SpriteBankCache.openReader(this.cacheManager, this.fingerprint, atlasLocation, packListHash);
	}

	public void submitSpriteBankWrite(SpriteBankCache.BankData data) {
		if (data == null || !this.layerState.isEnabled(LayerId.LAYER_2_ATLAS) || this.closed.get()) {
			return;
		}
		try {
			this.writerExecutor.execute(() -> {
				if (this.closed.get()) {
					return;
				}
				try {
					SpriteBankCache.write(this.cacheManager, this.fingerprint, data);
					this.spriteBanksWritten.increment();
				} catch (Throwable t) {
					this.logger.warn("[WarpThread] Failed to write sprite bank cache for {}: {}",
						data.atlasLocation(), t.getMessage());
				}
			});
		} catch (Throwable _) {
			// Executor already shut down.
		}
	}

	public void recordSpriteBankHit() {
		this.spriteBankHits.increment();
	}

	public void recordSpriteBankNanos(long nanos) {
		if (nanos > 0L) {
			this.spriteBankNanos.add(nanos);
		}
	}

	public double restoreMillis() {
		return this.restoreNanos.sum() / 1_000_000.0;
	}

	public String formatStats(DeferredDfuController dfu) {
		StringBuilder sb = new StringBuilder(288);
		sb.append("Layer 2 Atlas Stats    : hits=").append(this.cacheHits.sum())
			.append(", misses=").append(this.cacheMisses.sum())
			.append(", written=").append(this.atlasesWritten.sum())
			.append(", spritesRestored=").append(this.spritesRestored.sum())
			.append(String.format(java.util.Locale.ROOT, ", restoreCpuMs=%.1f", restoreMillis()))
			.append(", spriteBankHits=").append(this.spriteBankHits.sum())
			.append(", banksWritten=").append(this.spriteBanksWritten.sum())
			.append(String.format(java.util.Locale.ROOT, ", bankCpuMs=%.1f", this.spriteBankNanos.sum() / 1_000_000.0))
			.append(", fastStitch=").append(this.fastStitches.sum())
			.append('/').append(this.fastStitchedSprites.sum())
			.append(String.format(java.util.Locale.ROOT, " in %.1fms", this.fastStitchNanos.sum() / 1_000_000.0))
			.append(", fastUpload=").append(this.fastUploads.sum())
			.append('/').append(this.fastUploadedSprites.sum())
			.append(String.format(java.util.Locale.ROOT, " in %.1fms", this.fastUploadNanos.sum() / 1_000_000.0))
			.append(", unihexHits=").append(this.unihexHits.sum())
			.append(String.format(java.util.Locale.ROOT, ", unihexMs=%.1f", this.unihexRestoreNanos.sum() / 1_000_000.0))
			.append(", dfuDeferred=").append(dfu != null && dfu.wasDeferred());
		if (dfu != null && dfu.warmupMillis() >= 0.0) {
			sb.append(String.format(java.util.Locale.ROOT, ", dfuWarmupMs=%.1f", dfu.warmupMillis()));
		}
		sb.append(", overlayTrim=").append(this.overlayBypassed.sum() > 0);
		if (this.preloader.preloadWallMillis() > 0.0) {
			sb.append(String.format(
				java.util.Locale.ROOT,
				", preload=%d/%d/%d (%.1fms)",
				this.preloader.preloadedAtlasCount(),
				this.preloader.preloadedBankCount(),
				this.preloader.preloadedUnihexCount(),
				this.preloader.preloadWallMillis()
			));
		}
		return sb.toString();
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		this.preloader.close();
		this.writerExecutor.shutdown();
		try {
			if (!this.writerExecutor.awaitTermination(5L, TimeUnit.SECONDS)) {
				this.writerExecutor.shutdownNow();
			}
		} catch (InterruptedException _) {
			this.writerExecutor.shutdownNow();
			Thread.currentThread().interrupt();
		}
	}
}
