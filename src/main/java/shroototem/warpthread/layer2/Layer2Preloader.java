package shroototem.warpthread.layer2;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.Clamp;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class Layer2Preloader implements AutoCloseable {
	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint fingerprint;
	private final Logger logger;
	private final AtomicBoolean started = new AtomicBoolean(false);
	private final AtomicBoolean closed = new AtomicBoolean(false);

	private final ConcurrentHashMap<String, CompletableFuture<Optional<AtlasCacheData.CachedAtlasData>>> atlasFutures =
		new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, CompletableFuture<Optional<SpriteBankCache.PreloadedBank>>> bankFutures =
		new ConcurrentHashMap<>();
	private final ConcurrentHashMap<String, CompletableFuture<Optional<UnihexCacheCodec.CachedUnihexTable>>> unihexFutures =
		new ConcurrentHashMap<>();

	private final LongAdder preloadedAtlases = new LongAdder();
	private final LongAdder preloadedBanks = new LongAdder();
	private final LongAdder preloadedUnihex = new LongAdder();
	private final AtomicLong preloadStartNanos = new AtomicLong(0L);
	private final AtomicLong preloadEndNanos = new AtomicLong(0L);
	private volatile ExecutorService executor;

	public Layer2Preloader(ArenaCacheManager cacheManager, ModpackFingerprint fingerprint, Logger logger) {
		this.cacheManager = cacheManager;
		this.fingerprint = fingerprint;
		this.logger = logger;
	}

	public void startAsync() {
		if (this.closed.get() || !this.started.compareAndSet(false, true)) {
			return;
		}
		Path dir = this.cacheManager.cacheDir();
		if (!Files.isDirectory(dir)) {
			return;
		}
		List<String> banks = new ArrayList<>();
		List<String> atlases = new ArrayList<>();
		List<String> unihex = new ArrayList<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.bin")) {
			for (Path entry : stream) {
				Path namePath = entry.getFileName();
				if (namePath == null || !Files.isRegularFile(entry)) {
					continue;
				}
				String name = namePath.toString();
				if (name.startsWith(ArenaCacheManager.SPRITE_BANK_FILE_PREFIX)) {
					banks.add(name);
				} else if (name.startsWith(ArenaCacheManager.ATLAS_FILE_PREFIX)) {
					atlases.add(name);
				} else if (name.startsWith(ArenaCacheManager.UNIHEX_FILE_PREFIX)) {
					unihex.add(name);
				}
			}
		} catch (IOException ignored) {
			return;
		}

		int totalTasks = banks.size() + atlases.size() + unihex.size();
		if (totalTasks == 0) {
			return;
		}

		// Keep speculative preload inside its own small low-priority ForkJoinPool so parallelStream()
		// inside SpriteBankCache/AtlasCacheCodec never floods ForkJoinPool.commonPool() or starves
		// critical-path mod/client startup threads.
		int threads = Clamp.of(Runtime.getRuntime().availableProcessors() / 6, 2, 4);
		AtomicInteger tid = new AtomicInteger(1);
		ForkJoinPool pool = new ForkJoinPool(threads, fjPool -> {
			ForkJoinWorkerThread t = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(fjPool);
			t.setName("WarpThread-L2Preload-" + tid.getAndIncrement());
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		}, null, false);
		this.executor = pool;
		this.preloadStartNanos.set(System.nanoTime());

		AtomicInteger remaining = new AtomicInteger(totalTasks);
		Runnable markDone = () -> {
			if (remaining.decrementAndGet() == 0) {
				this.preloadEndNanos.set(System.nanoTime());
				double ms = preloadWallMillis();
				this.logger.info(
					"[WarpThread] Layer 2 preload finished in {} ms (atlases={}, banks={}, unihex={}).",
					String.format(Locale.ROOT, "%.1f", ms),
					this.preloadedAtlases.sum(),
					this.preloadedBanks.sum(),
					this.preloadedUnihex.sum()
				);
			}
		};

		// Submit largest sprite banks first so blocks.png / gui.png finish ahead of Resource Reload.
		for (String fileName : banks) {
			CompletableFuture<Optional<SpriteBankCache.PreloadedBank>> future = CompletableFuture.supplyAsync(() -> {
				if (this.closed.get()) {
					return Optional.empty();
				}
				try {
					Optional<SpriteBankCache.PreloadedBank> res =
						SpriteBankCache.preloadFile(this.cacheManager, this.fingerprint, fileName);
					if (res.isPresent()) {
						this.preloadedBanks.increment();
					}
					return res;
				} finally {
					markDone.run();
				}
			}, pool);
			this.bankFutures.put(fileName, future);
		}
		for (String fileName : atlases) {
			CompletableFuture<Optional<AtlasCacheData.CachedAtlasData>> future = CompletableFuture.supplyAsync(() -> {
				if (this.closed.get()) {
					return Optional.empty();
				}
				try {
					Optional<AtlasCacheData.CachedAtlasData> res =
						AtlasCacheCodec.readFileUnchecked(this.cacheManager, this.fingerprint, fileName);
					if (res.isPresent()) {
						this.preloadedAtlases.increment();
					}
					return res;
				} finally {
					markDone.run();
				}
			}, pool);
			this.atlasFutures.put(fileName, future);
		}
		for (String fileName : unihex) {
			CompletableFuture<Optional<UnihexCacheCodec.CachedUnihexTable>> future = CompletableFuture.supplyAsync(() -> {
				if (this.closed.get()) {
					return Optional.empty();
				}
				try {
					Optional<UnihexCacheCodec.CachedUnihexTable> res =
						UnihexCacheCodec.readFileUnchecked(this.cacheManager, this.fingerprint, fileName);
					if (res.isPresent()) {
						this.preloadedUnihex.increment();
					}
					return res;
				} finally {
					markDone.run();
				}
			}, pool);
			this.unihexFutures.put(fileName, future);
		}

		this.logger.info(
			"[WarpThread] Started speculative Layer 2 preload ({} banks, {} atlases, {} unihex on {} threads).",
			banks.size(), atlases.size(), unihex.size(), threads
		);
	}

	public Optional<AtlasCacheData.CachedAtlasData> takePreloadedAtlas(
		String atlasLocation,
		int requestedMipLevel,
		int maxTextureSize,
		long packListHash
	) {
		String fileName = AtlasCacheCodec.fileNameFor(atlasLocation);
		CompletableFuture<Optional<AtlasCacheData.CachedAtlasData>> future = this.atlasFutures.remove(fileName);
		if (future == null) {
			return Optional.empty();
		}
		try {
			Optional<AtlasCacheData.CachedAtlasData> opt = future.join();
			if (opt.isEmpty()) {
				return Optional.empty();
			}
			AtlasCacheData.CachedAtlasData data = opt.get();
			if (!data.atlasLocation().equals(atlasLocation)
				|| data.requestedMipLevel() != requestedMipLevel
				|| data.maxSupportedTextureSize() != maxTextureSize
				|| data.packListHash() != packListHash) {
				return Optional.empty();
			}
			return opt;
		} catch (Throwable ignored) {
			return Optional.empty();
		}
	}

	public Optional<SpriteBankCache.PreloadedBank> takePreloadedSpriteBank(String atlasLocation, long packListHash) {
		String fileName = SpriteBankCache.fileNameFor(atlasLocation);
		CompletableFuture<Optional<SpriteBankCache.PreloadedBank>> future = this.bankFutures.remove(fileName);
		if (future == null) {
			return Optional.empty();
		}
		try {
			Optional<SpriteBankCache.PreloadedBank> opt = future.join();
			if (opt.isEmpty()) {
				return Optional.empty();
			}
			SpriteBankCache.PreloadedBank bank = opt.get();
			if (!bank.atlasLocation().equals(atlasLocation) || bank.packListHash() != packListHash) {
				bank.sprites().clear();
				return Optional.empty();
			}
			return opt;
		} catch (Throwable ignored) {
			return Optional.empty();
		}
	}

	public Optional<UnihexCacheCodec.CachedUnihexTable> takePreloadedUnihex(String key, long configHash) {
		String fileName = UnihexCacheCodec.fileNameFor(key);
		CompletableFuture<Optional<UnihexCacheCodec.CachedUnihexTable>> future = this.unihexFutures.remove(fileName);
		if (future == null) {
			return Optional.empty();
		}
		try {
			Optional<UnihexCacheCodec.CachedUnihexTable> opt = future.join();
			if (opt.isEmpty()) {
				return Optional.empty();
			}
			UnihexCacheCodec.CachedUnihexTable table = opt.get();
			if (!table.key().equals(key) || table.configHash() != configHash) {
				return Optional.empty();
			}
			return opt;
		} catch (Throwable ignored) {
			return Optional.empty();
		}
	}

	public long preloadedAtlasCount() {
		return this.preloadedAtlases.sum();
	}

	public long preloadedBankCount() {
		return this.preloadedBanks.sum();
	}

	public long preloadedUnihexCount() {
		return this.preloadedUnihex.sum();
	}

	public double preloadWallMillis() {
		long start = this.preloadStartNanos.get();
		if (start == 0L) {
			return 0.0;
		}
		long end = this.preloadEndNanos.get();
		return Math.max(0L, (end > 0L ? end : System.nanoTime()) - start) / 1_000_000.0;
	}

	public void clearUnused() {
		for (CompletableFuture<?> f : this.atlasFutures.values()) {
			f.cancel(false);
		}
		this.atlasFutures.clear();
		for (CompletableFuture<Optional<SpriteBankCache.PreloadedBank>> f : this.bankFutures.values()) {
			if (f.isDone() && !f.isCompletedExceptionally() && !f.isCancelled()) {
				try {
					f.join().ifPresent(b -> b.sprites().clear());
				} catch (Throwable ignored) {
					// Ignore.
				}
			} else {
				f.cancel(false);
			}
		}
		this.bankFutures.clear();
		for (CompletableFuture<?> f : this.unihexFutures.values()) {
			f.cancel(false);
		}
		this.unihexFutures.clear();
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		clearUnused();
		ExecutorService pool = this.executor;
		this.executor = null;
		if (pool != null) {
			pool.shutdown();
			try {
				if (!pool.awaitTermination(2L, TimeUnit.SECONDS)) {
					pool.shutdownNow();
				}
			} catch (InterruptedException ignored) {
				pool.shutdownNow();
				Thread.currentThread().interrupt();
			}
		}
	}
}
