package shroototem.warpthread.client.mixin;

import java.util.Collection;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.atlas.SpriteResourceLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer2.AtlasPreCompositeCache;
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.client.layer2.ClientSpriteBankBridge;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheData;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.SpriteBankCache;

@Mixin(SpriteLoader.class)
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

	@SuppressWarnings({"rawtypes", "unchecked"})
	@Redirect(
		method = "lambda$stitch$2(Ljava/util/Map;I)V",
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/Collection;forEach(Ljava/util/function/Consumer;)V"
		)
	)
	private static void warpthread$parallelMipmapLoop(Collection values, Consumer action) {
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS) && values.size() >= 128) {
			values.parallelStream().forEach(action);
		} else {
			values.forEach(action);
		}
	}

	@Shadow
	public abstract CompletableFuture<SpriteLoader.Preparations> loadAndStitch(
		ResourceManager resourceManager,
		Identifier atlasId,
		int mipLevel,
		Executor executor,
		Set<MetadataSectionType<?>> additionalMetadata
	);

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
		long packListHash = ClientAtlasCacheBridge.computePackListHash(resourceManager);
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
				if (spriteCount >= 1000) {
					CompletableFuture<Void> readyWithPreComp = prep.readyForUpload()
						.thenRunAsync(() -> AtlasPreCompositeCache.preCompositeIfEligible(prep), executor);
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

	@ModifyVariable(method = "loadAndStitch", at = @At("STORE"), ordinal = 0)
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
		long packListHash = ClientAtlasCacheBridge.computePackListHash(resourceManager);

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
			future = future.whenComplete((_, _) -> {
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
		long packListHash = ClientAtlasCacheBridge.computePackListHash(resourceManager);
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
				AtlasPreCompositeCache.preCompositeIfEligible(prep);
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
