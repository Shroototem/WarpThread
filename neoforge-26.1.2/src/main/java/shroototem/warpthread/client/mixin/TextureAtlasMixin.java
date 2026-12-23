package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer2.AtlasPreCompositeCache;
import shroototem.warpthread.client.layer2.WarpThreadSpriteContentsBridge;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.AtlasPixelCompositor;

@Mixin(TextureAtlas.class)
public abstract class TextureAtlasMixin {
	@Shadow
	@Final
	private Identifier location;

	@Shadow
	private List<TextureAtlasSprite> sprites;

	@Shadow
	private List<SpriteContents.AnimationState> animatedTexturesStates;

	@Shadow
	private GpuBuffer spriteUbos;

	@Shadow
	private int width;

	@Shadow
	private int height;

	@Shadow
	private int maxMipLevel;

	@Shadow
	private int mipLevelCount;

	@Shadow
	private void uploadAnimationFrames() {
		throw new AssertionError();
	}

	@Unique
	private static final int WARPTHREAD$ANIM_DRAIN_PER_TICK = 64;

	@Unique
	private record PendingAnimation(TextureAtlasSprite sprite, GpuBufferSlice uboSlice, int stride) {
	}

	@Unique
	private AtlasPreCompositeCache.PreCompositedAtlas warpthread$preComposited;

	@Unique
	private final ArrayDeque<PendingAnimation> warpthread$pendingAnimations = new ArrayDeque<>();

	@Unique
	private boolean warpthread$firstDrawPending;

	@Inject(method = "upload", at = @At("HEAD"))
	private void warpthread$takePreComposited(SpriteLoader.Preparations preparations, CallbackInfo ci) {
		this.warpthread$pendingAnimations.clear();
		this.warpthread$preComposited = AtlasPreCompositeCache.take(preparations);
	}

	@Redirect(
		method = "upload",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;createAnimationState(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;I)Lnet/minecraft/client/renderer/texture/SpriteContents$AnimationState;"
		)
	)
	private SpriteContents.AnimationState warpthread$deferAnimationStateCreation(
		TextureAtlasSprite sprite,
		GpuBufferSlice uboSlice,
		int stride
	) {
		AtlasPreCompositeCache.PreCompositedAtlas pre = this.warpthread$preComposited;
		if (!WarpThreadRuntime.isBootCompleted()
			&& WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)
			&& pre != null
			&& pre.animated().contains(sprite)) {
			this.warpthread$pendingAnimations.addLast(new PendingAnimation(sprite, uboSlice, stride));
			return null;
		}
		return sprite.createAnimationState(uboSlice, stride);
	}

	@Inject(method = "upload", at = @At("RETURN"))
	private void warpthread$cleanupPreComposited(SpriteLoader.Preparations preparations, CallbackInfo ci) {
		if (!this.warpthread$pendingAnimations.isEmpty() && !(this.animatedTexturesStates instanceof ArrayList)) {
			this.animatedTexturesStates = new ArrayList<>(this.animatedTexturesStates);
		}
		AtlasPreCompositeCache.PreCompositedAtlas leftover = this.warpthread$preComposited;
		this.warpthread$preComposited = null;
		if (leftover != null) {
			AtlasPreCompositeCache.closeImages(leftover.levels());
		}
	}

	@Inject(method = "cycleAnimationFrames", at = @At("HEAD"))
	private void warpthread$drainDeferredAnimations(CallbackInfo ci) {
		if (this.warpthread$firstDrawPending) {
			this.warpthread$firstDrawPending = false;
			this.uploadAnimationFrames();
		}
		if (!WarpThreadRuntime.isBootCompleted() || this.warpthread$pendingAnimations.isEmpty()) {
			return;
		}
		if (this.spriteUbos == null || this.spriteUbos.isClosed()) {
			this.warpthread$pendingAnimations.clear();
			return;
		}
		if (!(this.animatedTexturesStates instanceof ArrayList)) {
			this.animatedTexturesStates = new ArrayList<>(this.animatedTexturesStates);
		}
		int drained = 0;
		while (drained < WARPTHREAD$ANIM_DRAIN_PER_TICK && !this.warpthread$pendingAnimations.isEmpty()) {
			PendingAnimation pending = this.warpthread$pendingAnimations.pollFirst();
			try {
				SpriteContents.AnimationState state = pending.sprite().createAnimationState(pending.uboSlice(), pending.stride());
				if (state != null) {
					this.animatedTexturesStates.add(state);
				}
			} catch (Throwable t) {
				WarpThread.LOGGER.warn("[WarpThread] Deferred AnimationState creation failed for {} ({}).",
					pending.sprite().contents().name(), t.getMessage());
			}
			drained++;
		}
	}

	@Inject(method = "clearTextureData", at = @At("HEAD"))
	private void warpthread$clearPendingOnClear(CallbackInfo ci) {
		this.warpthread$firstDrawPending = false;
		this.warpthread$pendingAnimations.clear();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void warpthread$clearPendingOnClose(CallbackInfo ci) {
		this.warpthread$firstDrawPending = false;
		this.warpthread$pendingAnimations.clear();
	}

	@Inject(method = "uploadInitialContents", at = @At("HEAD"), cancellable = true)
	private void warpthread$fastUploadInitialContents(CallbackInfo ci) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)
			|| this.sprites == null
			|| this.sprites.size() < 64
			|| this.width <= 0
			|| this.height <= 0
			|| this.maxMipLevel < 0
			|| this.mipLevelCount != this.maxMipLevel + 1) {
			return;
		}
		GpuTexture destTex = ((AbstractTexture) (Object) this).getTexture();
		if (destTex == null || destTex.isClosed() || (destTex.usage() & GpuTexture.USAGE_COPY_DST) == 0) {
			return;
		}

		AtlasPreCompositeCache.PreCompositedAtlas preEntry = this.warpthread$preComposited;
		NativeImage[] pre = preEntry != null ? preEntry.levels() : null;
		if (pre != null && pre.length == this.mipLevelCount) {
			this.warpthread$preComposited = null;
			int uploadedCount = this.sprites.size() - this.animatedTexturesStates.size();
			long t0 = System.nanoTime();
			long writeNanos = 0L;
			long animNanos = 0L;
			try {
				long w0 = System.nanoTime();
				for (int level = 0; level <= this.maxMipLevel; level++) {
					NativeImage img = pre[level];
					int mipW = this.width >> level;
					int mipH = this.height >> level;
					if (img == null || img.isClosed() || img.getWidth() != mipW || img.getHeight() != mipH) {
						AtlasPreCompositeCache.closeImages(pre);
						pre = null;
						break;
					}
					RenderSystem.getDevice().createCommandEncoder().writeToTexture(
						destTex, img, level, 0, 0, 0, mipW, mipH, 0, 0
					);
					img.close();
					pre[level] = null;
				}
				writeNanos = System.nanoTime() - w0;
			} catch (Throwable t) {
				AtlasPreCompositeCache.closeImages(pre);
				WarpThread.LOGGER.warn("[WarpThread] Pre-composited FastAtlasUpload failed for {} ({}); falling back.",
					this.location, t.getMessage());
				pre = null;
			}
			if (pre != null) {
				// Sprites that are not in the image still have to draw themselves. That makes the driver finish the
				// upload first, so while the loading screen is up it waits for the next tick.
				if (WarpThreadRuntime.isBootCompleted()) {
					long a0 = System.nanoTime();
					this.uploadAnimationFrames();
					animNanos = System.nanoTime() - a0;
				} else {
					this.warpthread$firstDrawPending = true;
				}
				long elapsedNanos = System.nanoTime() - t0;
				AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
				if (service != null) {
					service.recordFastUpload(elapsedNanos, uploadedCount);
				}
				double elapsedMs = elapsedNanos / 1_000_000.0;
				if (uploadedCount >= 1000 || elapsedMs >= 25.0) {
					WarpThread.LOGGER.info(
						"[WarpThread] FastAtlasUpload (pre-composited) uploaded {} sprites for {} ({}x{}, mips={}) in {} ms (writeMs={}, animMs={}, deferredAnim={}).",
						uploadedCount,
						this.location, this.width, this.height, this.mipLevelCount,
						String.format(Locale.ROOT, "%.1f", elapsedMs),
						String.format(Locale.ROOT, "%.1f", writeNanos / 1_000_000.0),
						String.format(Locale.ROOT, "%.1f", animNanos / 1_000_000.0),
						this.warpthread$pendingAnimations.size()
					);
				}
				ci.cancel();
				return;
			}
		}

		List<TextureAtlasSprite> staticSprites = new ArrayList<>(this.sprites.size());
		for (int i = 0; i < this.sprites.size(); i++) {
			TextureAtlasSprite sprite = this.sprites.get(i);
			if (!sprite.contents().isAnimated()) {
				staticSprites.add(sprite);
			}
		}
		if (staticSprites.isEmpty()) {
			return;
		}

		// Pre-validate every static sprite & mip level before allocating the composite buffer.
		for (int level = 0; level <= this.maxMipLevel; level++) {
			int mipW = this.width >> level;
			int mipH = this.height >> level;
			if (mipW <= 0 || mipH <= 0 || (long) mipW * mipH * 4L > Integer.MAX_VALUE) {
				return;
			}
		}

		for (int i = 0; i < staticSprites.size(); i++) {
			TextureAtlasSprite sprite = staticSprites.get(i);
			SpriteContents contents = sprite.contents();
			if (!(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
				return;
			}
			NativeImage[] mips = bridge.warpthread$getByMipLevel();
			if (mips == null || mips.length < this.mipLevelCount) {
				return;
			}
			int pad = ((TextureAtlasSpriteAccessor) sprite).warpthread$getPadding();
			for (int level = 0; level <= this.maxMipLevel; level++) {
				NativeImage src = mips[level];
				if (src == null || src.isClosed() || src.format() != NativeImage.Format.RGBA) {
					return;
				}
				int mipW = this.width >> level;
				int mipH = this.height >> level;
				int sw = contents.width() >> level;
				int sh = contents.height() >> level;
				int lpad = pad >> level;
				int dx = sprite.getX() >> level;
				int dy = sprite.getY() >> level;
				if (sw <= 0 || sh <= 0 || src.getWidth() < sw || src.getHeight() < sh
					|| dx < 0 || dy < 0 || lpad < 0
					|| dx + sw + lpad * 2 > mipW || dy + sh + lpad * 2 > mipH) {
					return;
				}
			}
		}

		long t0 = System.nanoTime();
		try {
			for (int level = 0; level <= this.maxMipLevel; level++) {
				int mipW = this.width >> level;
				int mipH = this.height >> level;
				int lvl = level;
				try (NativeImage composite = new NativeImage(NativeImage.Format.RGBA, mipW, mipH, true)) {
					ByteBuffer dstBuf = MemoryUtil.memByteBuffer(composite.getPointer(), mipW * mipH * 4);
					IntStream.range(0, staticSprites.size()).parallel().forEach(i -> {
						TextureAtlasSprite sprite = staticSprites.get(i);
						SpriteContents contents = sprite.contents();
						NativeImage src = ((WarpThreadSpriteContentsBridge) contents).warpthread$getByMipLevel()[lvl];
						int sw = contents.width() >> lvl;
						int sh = contents.height() >> lvl;
						int pad = ((TextureAtlasSpriteAccessor) sprite).warpthread$getPadding() >> lvl;
						int dx = sprite.getX() >> lvl;
						int dy = sprite.getY() >> lvl;
						ByteBuffer srcBuf = MemoryUtil.memByteBuffer(src.getPointer(), src.getWidth() * src.getHeight() * 4);
						AtlasPixelCompositor.blitSpriteWithPadding(
							srcBuf, src.getWidth(), sw, sh,
							dstBuf, mipW, dx, dy, pad
						);
					});
					RenderSystem.getDevice().createCommandEncoder().writeToTexture(
						destTex, composite, lvl, 0, 0, 0, mipW, mipH, 0, 0
					);
				}
			}
		} catch (Throwable t) {
			WarpThread.LOGGER.warn("[WarpThread] FastAtlasUpload failed for {} ({}); falling back to vanilla upload.",
				this.location, t.getMessage());
			return;
		}

		this.uploadAnimationFrames();
		long elapsedNanos = System.nanoTime() - t0;
		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service != null) {
			service.recordFastUpload(elapsedNanos, staticSprites.size());
		}
		double elapsedMs = elapsedNanos / 1_000_000.0;
		if (staticSprites.size() >= 1000 || elapsedMs >= 25.0) {
			WarpThread.LOGGER.info(
				"[WarpThread] FastAtlasUpload uploaded {} static sprites for {} ({}x{}, mips={}) in {} ms.",
				staticSprites.size(), this.location, this.width, this.height, this.mipLevelCount,
				String.format(Locale.ROOT, "%.1f", elapsedMs)
			);
		}
		ci.cancel();
	}
}
