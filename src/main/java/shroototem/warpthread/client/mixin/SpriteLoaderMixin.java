package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer2.AtlasPreCompositeCache;
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.client.layer2.ClientSpriteBankBridge;
import shroototem.warpthread.client.layer2.PackListHash;
import shroototem.warpthread.layer0.Clamp;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer2.AtlasCacheData;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.SpriteBankCache;

@Mixin(value = SpriteLoader.class, priority = 500)
public abstract class SpriteLoaderMixin {
	@Shadow
	@Final
	private Identifier location;

	@Shadow
	@Final
	private int maxSupportedTextureSize;

	@Unique
	private static final ThreadLocal<Boolean> warpthread$bypassCache = ThreadLocal.withInitial(() -> Boolean.FALSE);

	@Unique
	private SpriteBankCache.Reader warpthread$activeSpriteBank;

	@Unique
	private SpriteBankCache.PreloadedBank warpthread$activePreloadedBank;

	@Unique
	private final AtomicInteger warpthread$bankHits = new AtomicInteger();

	@Shadow
	public abstract CompletableFuture<SpriteLoader.Preparations> loadAndStitch(
		ResourceManager resourceManager,
		Identifier atlasId,
		int mipLevel,
		Executor executor,
		Set<MetadataSectionType<?>> additionalMetadata
	);

	//? if >=26.1 {
	/**
	 * Replaces 70k+ per-sprite {@code CompletableFuture.supplyAsync} + {@code Util.sequence} binary-tree nodes
	 * with dynamic work-stealing batches of 16 on the same reload executor, avoiding both future-tree overhead
	 * and static-chunk tail stragglers while preserving exact result order.
	 */
	@Inject(method = "runSpriteSuppliers", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$chunkedRunSpriteSuppliers(
		SpriteResourceLoader spriteResourceLoader,
		List<SpriteSource.Loader> suppliers,
		Executor executor,
		CallbackInfoReturnable<CompletableFuture<List<SpriteContents>>> cir
	) {
		int size = suppliers.size();
		if (size < 256 || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return;
		}
		final int batch = 16;
		int cpus = Runtime.getRuntime().availableProcessors();
		int workerCount = Clamp.of(cpus, 4, Math.min(24, (size + batch - 1) / batch));
		SpriteContents[] results = new SpriteContents[size];
		AtomicInteger cursor = new AtomicInteger(0);
		CompletableFuture<?>[] tasks = new CompletableFuture<?>[workerCount];
		Runnable worker = () -> {
			for (int start = cursor.getAndAdd(batch); start < size; start = cursor.getAndAdd(batch)) {
				int end = Math.min(start + batch, size);
				for (int i = start; i < end; i++) {
					results[i] = suppliers.get(i).get(spriteResourceLoader);
				}
			}
		};
		for (int w = 0; w < workerCount; w++) {
			tasks[w] = CompletableFuture.runAsync(worker, executor);
		}
		cir.setReturnValue(CompletableFuture.allOf(tasks).thenApply(v -> {
			List<SpriteContents> list = new ArrayList<>(size);
			for (SpriteContents sprite : results) {
				if (sprite != null) {
					list.add(sprite);
				}
			}
			return list;
		}));
	}
	//?}

	@Inject(method = "loadAndStitch", at = @At("HEAD"), cancellable = true)
	private void warpthread$tryLoadCachedAtlas(
		ResourceManager resourceManager,
		Identifier atlasId,
		int mipLevel,
		Executor executor,
		Set<MetadataSectionType<?>> additionalMetadata,
		CallbackInfoReturnable<CompletableFuture<SpriteLoader.Preparations>> cir
	) {
		if (Boolean.TRUE.equals(warpthread$bypassCache.get())) {
			return;
		}
		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return;
		}
		String atlasKey = this.location.toString();
		if (!service.hasCacheFile(atlasKey)) {
			return;
		}

		long atlasStartNanos = System.nanoTime();
		long packListHash = PackListHash.compute(resourceManager);
		CompletableFuture<Optional<SpriteLoader.Preparations>> cachedAttempt = CompletableFuture.supplyAsync(() -> {
			long t0 = System.nanoTime();
			Optional<AtlasCacheData.CachedAtlasData> cached =
				service.tryRead(atlasKey, mipLevel, this.maxSupportedTextureSize, packListHash);
			if (cached.isEmpty()) {
				return Optional.empty();
			}
			try {
				SpriteLoader.Preparations prep = ClientAtlasCacheBridge.loadCachedPreparations(cached.get(), this.location);
				service.recordRestoreNanos(System.nanoTime() - t0);
				return Optional.of(prep);
			} catch (Throwable t) {
				WarpThread.LOGGER.warn("[WarpThread] Failed restoring cached atlas {} ({}); falling back to vanilla stitch.",
					atlasKey, t.getMessage());
				return Optional.empty();
			}
		}, executor);

		CompletableFuture<SpriteLoader.Preparations> result = cachedAttempt.thenCompose(opt -> {
			if (opt.isPresent()) {
				SpriteLoader.Preparations prep = opt.get();
				double elapsedMs = (System.nanoTime() - atlasStartNanos) / 1_000_000.0;
				int spriteCount = prep.regions() != null ? prep.regions().size() : 0;
				if (elapsedMs >= 500.0 || spriteCount >= 100) {
					WarpThread.LOGGER.info("[WarpThread] Atlas {} {} in {} ms (sprites={}, {}x{}).",
						atlasKey, "cached", String.format(Locale.ROOT, "%.1f", elapsedMs),
						spriteCount, prep.width(), prep.height());
				}
				if (spriteCount >= 64 || (long) prep.width() * prep.height() >= 1024L * 1024L) {
					CompletableFuture<Void> readyWithPreComp = prep.readyForUpload()
						.thenRunAsync(() -> AtlasPreCompositeCache.preCompositeIfEligible(prep, this.location), executor);
					return CompletableFuture.completedFuture(new SpriteLoader.Preparations(
						prep.width(),
						prep.height(),
						prep.mipLevel(),
						prep.missing(),
						prep.regions(),
						readyWithPreComp
					));
				}
				return CompletableFuture.completedFuture(prep);
			}
			warpthread$bypassCache.set(Boolean.TRUE);
			try {
				return loadAndStitch(resourceManager, atlasId, mipLevel, executor, additionalMetadata);
			} finally {
				warpthread$bypassCache.set(Boolean.FALSE);
			}
		});
		cir.setReturnValue(result);
	}

	@ModifyExpressionValue(
		method = "loadAndStitch",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/client/renderer/texture/atlas/SpriteResourceLoader;create(Ljava/util/Set;)Lnet/minecraft/client/renderer/texture/atlas/SpriteResourceLoader;"
		),
		require = 0
	)
	private SpriteResourceLoader warpthread$wrapSpriteResourceLoader(
		SpriteResourceLoader original,
		ResourceManager resourceManager,
		Identifier atlasId,
		int mipLevel,
		Executor executor,
		Set<MetadataSectionType<?>> additionalMetadata
	) {
		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return original;
		}
		String atlasKey = this.location.toString();
		long packListHash = PackListHash.compute(resourceManager);

		Optional<SpriteBankCache.PreloadedBank> preloadedOpt = service.takePreloadedSpriteBank(atlasKey, packListHash);
		if (preloadedOpt.isPresent()) {
			SpriteBankCache.PreloadedBank preloaded = preloadedOpt.get();
			this.warpthread$activePreloadedBank = preloaded;
			this.warpthread$bankHits.set(0);
			//? if neoforge {
			/*return (id, resource, constructor) -> {
			*///?} else {
			return (id, resource) -> {
			//?}
				long t0 = System.nanoTime();
				SpriteBankCache.CachedBankSprite entry = preloaded.takeSprite(id.toString());
				SpriteContents cached = entry != null ? ClientSpriteBankBridge.tryLoadSprite(entry, id) : null;
				if (cached != null) {
					service.recordSpriteBankHit();
					service.recordSpriteBankNanos(System.nanoTime() - t0);
					this.warpthread$bankHits.incrementAndGet();
					return cached;
				}
				//? if neoforge {
				/*return original.loadSprite(id, resource, constructor);
				*///?} else {
				return original.loadSprite(id, resource);
				//?}
			};
		}

		if (!service.hasSpriteBankFile(atlasKey)) {
			return original;
		}
		Optional<SpriteBankCache.Reader> readerOpt = service.openSpriteBank(atlasKey, packListHash);
		if (readerOpt.isEmpty()) {
			return original;
		}
		SpriteBankCache.Reader reader = readerOpt.get();
		this.warpthread$activeSpriteBank = reader;
		this.warpthread$bankHits.set(0);
		//? if neoforge {
		/*return (id, resource, constructor) -> {
		*///?} else {
		return (id, resource) -> {
		//?}
			long t0 = System.nanoTime();
			SpriteContents cached = ClientSpriteBankBridge.tryLoadSprite(reader, id);
			if (cached != null) {
				service.recordSpriteBankHit();
				service.recordSpriteBankNanos(System.nanoTime() - t0);
				this.warpthread$bankHits.incrementAndGet();
				return cached;
			}
			//? if neoforge {
			/*return original.loadSprite(id, resource, constructor);
			*///?} else {
			return original.loadSprite(id, resource);
			//?}
		};
	}

	@Inject(method = "loadAndStitch", at = @At("RETURN"), cancellable = true)
	private void warpthread$captureAtlasForCache(
		ResourceManager resourceManager,
		Identifier atlasId,
		int mipLevel,
		Executor executor,
		Set<MetadataSectionType<?>> additionalMetadata,
		CallbackInfoReturnable<CompletableFuture<SpriteLoader.Preparations>> cir
	) {
		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return;
		}
		CompletableFuture<SpriteLoader.Preparations> future = cir.getReturnValue();
		if (future == null) {
			return;
		}
		// Only attach snapshot when running vanilla stitch (when HEAD bypassed or file didn't exist).
		String atlasKey = this.location.toString();
		if (!Boolean.TRUE.equals(warpthread$bypassCache.get()) && service.hasCacheFile(atlasKey)) {
			return;
		}
		final SpriteBankCache.Reader activeBank = this.warpthread$activeSpriteBank;
		this.warpthread$activeSpriteBank = null;
		final SpriteBankCache.PreloadedBank activePreloaded = this.warpthread$activePreloadedBank;
		this.warpthread$activePreloadedBank = null;
		final AtomicInteger bankHitCounter = this.warpthread$bankHits;
		if (activeBank != null || activePreloaded != null) {
			future = future.whenComplete((result, error) -> {
				int hits = bankHitCounter.getAndSet(0);
				if (activeBank != null) {
					activeBank.close();
				}
				if (activePreloaded != null) {
					activePreloaded.sprites().clear();
				}
				if (hits > 0) {
					WarpThread.LOGGER.info("[WarpThread] SpriteBank restored {} sprites for {}{}.",
						hits, atlasKey, activePreloaded != null ? " (preloaded)" : "");
				}
			});
		}

		long atlasStartNanos = System.nanoTime();
		long packListHash = PackListHash.compute(resourceManager);
		cir.setReturnValue(future.thenApply(prep -> {
			CompletableFuture<Void> readyWithSnapshot = prep.readyForUpload().thenRunAsync(() -> {
				double elapsedMs = (System.nanoTime() - atlasStartNanos) / 1_000_000.0;
				int spriteCount = prep.regions() != null ? prep.regions().size() : 0;
				if (elapsedMs >= 500.0) {
					WarpThread.LOGGER.info("[WarpThread] Atlas {} {} in {} ms (sprites={}, {}x{}).",
						atlasKey, "stitched", String.format(Locale.ROOT, "%.1f", elapsedMs),
						spriteCount, prep.width(), prep.height());
				}
				try {
					AtlasCacheData.CachedAtlasData snapshot = ClientAtlasCacheBridge.snapshotPreparations(
						prep, this.location, mipLevel, this.maxSupportedTextureSize, packListHash
					);
					if (snapshot != null) {
						service.submitWrite(snapshot);
					} else if (spriteCount >= 256 && !service.hasSpriteBankFile(atlasKey)) {
						SpriteBankCache.BankData bankData =
							ClientSpriteBankBridge.snapshotStandardSprites(prep, this.location, packListHash);
						if (bankData != null) {
							service.submitSpriteBankWrite(bankData);
						}
					}
				} catch (Throwable t) {
					WarpThread.LOGGER.warn("[WarpThread] Failed snapshotting atlas {} for cache: {}",
						atlasKey, t.getMessage());
				}
				AtlasPreCompositeCache.preCompositeIfEligible(prep, this.location);
			}, executor);
			return new SpriteLoader.Preparations(
				prep.width(),
				prep.height(),
				prep.mipLevel(),
				prep.missing(),
				prep.regions(),
				readyWithSnapshot
			);
		}));
	}
}
