package shroototem.warpthread.client.mixin;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.renderer.texture.SpriteLoader;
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
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheData;
import shroototem.warpthread.layer2.AtlasCacheService;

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
		if (additionalMetadata != null && !additionalMetadata.isEmpty()) {
			return;
		}
		String atlasKey = this.location.toString();
		if (!service.hasCacheFile(atlasKey)) {
			return;
		}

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
				return CompletableFuture.completedFuture(opt.get());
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
		if (additionalMetadata != null && !additionalMetadata.isEmpty()) {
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
		long packListHash = ClientAtlasCacheBridge.computePackListHash(resourceManager);
		cir.setReturnValue(future.thenApply(prep -> {
			CompletableFuture<Void> readyWithSnapshot = prep.readyForUpload().thenRunAsync(() -> {
				try {
					AtlasCacheData.CachedAtlasData snapshot = ClientAtlasCacheBridge.snapshotPreparations(
						prep, this.location, mipLevel, this.maxSupportedTextureSize, packListHash
					);
					if (snapshot != null) {
						service.submitWrite(snapshot);
					}
				} catch (Throwable t) {
					WarpThread.LOGGER.warn("[WarpThread] Failed snapshotting atlas {} for cache: {}",
						atlasKey, t.getMessage());
				}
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
