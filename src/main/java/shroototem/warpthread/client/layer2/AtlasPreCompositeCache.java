package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
//? if <26.2 {
/*import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
*///?}
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.mixin.AnimatedTextureAccessor;
import shroototem.warpthread.client.mixin.FrameInfoAccessor;
import shroototem.warpthread.client.mixin.TextureAtlasSpriteAccessor;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer2.AtlasPixelCompositor;
import shroototem.warpthread.layer4.MixinNeighbours;

public final class AtlasPreCompositeCache {
	//? if <26.2 {
	/*private static final int ATLAS_TEXTURE_USAGE =
		GpuTexture.USAGE_COPY_DST
			| GpuTexture.USAGE_COPY_SRC
			| GpuTexture.USAGE_TEXTURE_BINDING
			| GpuTexture.USAGE_RENDER_ATTACHMENT;

	public record PreUploadedGpu(
		GpuTexture texture,
		GpuTextureView textureView,
		GpuTextureView[] mipViews,
		long writeNanos
	) {
		public void close() {
			if (this.mipViews != null) {
				for (GpuTextureView view : this.mipViews) {
					if (view != null) {
						try {
							view.close();
						} catch (Throwable ignored) {
						}
					}
				}
			}
			if (this.textureView != null) {
				try {
					this.textureView.close();
				} catch (Throwable ignored) {
				}
			}
			if (this.texture != null) {
				try {
					this.texture.close();
				} catch (Throwable ignored) {
				}
			}
		}
	}
	*///?}

	public static final class PreCompositedAtlas {
		private final NativeImage[] levels;
		private final Map<Identifier, TextureAtlasSprite> immutableRegions;
		private final List<TextureAtlasSprite> allSprites;
		private final List<TextureAtlasSprite> animatedSprites;
		private final int width;
		private final int height;
		private final int maxMip;
		private final Identifier atlasLocation;
		private volatile boolean taken;
		//? if <26.2
		//private PreUploadedGpu preUploadedGpu;

		PreCompositedAtlas(
			NativeImage[] levels,
			Map<Identifier, TextureAtlasSprite> immutableRegions,
			List<TextureAtlasSprite> allSprites,
			List<TextureAtlasSprite> animatedSprites,
			int width,
			int height,
			int maxMip,
			Identifier atlasLocation
		) {
			this.levels = levels;
			this.immutableRegions = immutableRegions;
			this.allSprites = allSprites;
			this.animatedSprites = animatedSprites;
			this.width = width;
			this.height = height;
			this.maxMip = maxMip;
			this.atlasLocation = atlasLocation;
		}

		public NativeImage[] levels() {
			return this.levels;
		}

		public Map<Identifier, TextureAtlasSprite> immutableRegions() {
			return this.immutableRegions;
		}

		public List<TextureAtlasSprite> allSprites() {
			return this.allSprites;
		}

		public List<TextureAtlasSprite> animatedSprites() {
			return this.animatedSprites;
		}

		//? if <26.2 {
		/*public PreUploadedGpu takePreUploadedGpu() {
			PreUploadedGpu gpu = this.preUploadedGpu;
			this.preUploadedGpu = null;
			return gpu;
		}

		void preUploadOnRenderThread() {
			if (this.taken || this.preUploadedGpu != null || this.atlasLocation == null) {
				return;
			}
			if (SharedConstants.DEBUG_DUMP_TEXTURE_ATLAS || !canPreUploadToGpu()) {
				return;
			}
			GpuTexture tex = null;
			GpuTextureView mainView = null;
			GpuTextureView[] mipViews = null;
			try {
				long t0 = System.nanoTime();
				GpuDevice device = RenderSystem.getDevice();
				if (device == null) {
					return;
				}
				int mipCount = this.maxMip + 1;
				for (int level = 0; level <= this.maxMip; level++) {
					NativeImage img = this.levels[level];
					int mipW = this.width >> level;
					int mipH = this.height >> level;
					if (img == null || img.getPointer() == 0L || img.getWidth() != mipW || img.getHeight() != mipH) {
						return;
					}
				}
				tex = device.createTexture(
					this.atlasLocation::toString,
					ATLAS_TEXTURE_USAGE,
					TextureFormat.RGBA8,
					this.width,
					this.height,
					1,
					mipCount
				);
				mainView = device.createTextureView(tex);
				mipViews = new GpuTextureView[mipCount];
				for (int level = 0; level <= this.maxMip; level++) {
					mipViews[level] = device.createTextureView(tex, level, 1);
				}
				for (int level = 0; level <= this.maxMip; level++) {
					NativeImage img = this.levels[level];
					int mipW = this.width >> level;
					int mipH = this.height >> level;
					device.createCommandEncoder().writeToTexture(
						tex, img, level, 0, 0, 0, mipW, mipH, 0, 0
					);
				}
				long writeNanos = System.nanoTime() - t0;
				// Close CPU native images immediately now that upload succeeded.
				closeImages(this.levels);
				this.preUploadedGpu = new PreUploadedGpu(tex, mainView, mipViews, writeNanos);
			} catch (Throwable t) {
				new PreUploadedGpu(tex, mainView, mipViews, 0L).close();
				WarpThread.LOGGER.debug("[WarpThread] Speculative GPU pre-upload skipped for {}: {}",
					this.atlasLocation, t.getMessage());
			}
		}
		*///?}

		public void disposeUnused() {
			this.taken = true;
			closeImages(this.levels);
			//? if <26.2 {
			/*PreUploadedGpu gpu = this.preUploadedGpu;
			this.preUploadedGpu = null;
			if (gpu != null) {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null && !mc.isSameThread()) {
					mc.execute(gpu::close);
				} else {
					gpu.close();
				}
			}
			*///?}
		}
	}

	private record SpriteBlitSpec(TextureAtlasSprite sprite, int srcX, int srcY, boolean animated) {
	}

	private static final int MIN_SPRITES = 64;
	private static final long MIN_PIXELS = 1024L * 1024L;
	private static final int MAX_ENTRIES = 16;
	// Keyed by identity of Preparations.regions() so wrapped Preparations instances always match in O(1).
	private static final IdentityHashMap<Map<Identifier, TextureAtlasSprite>, PreCompositedAtlas> PRE_COMPOSITED =
		new IdentityHashMap<>();
	private static volatile Boolean gpuPreUploadAllowed;

	private AtlasPreCompositeCache() {
	}

	private static boolean canPreUploadToGpu() {
		Boolean allowed = gpuPreUploadAllowed;
		if (allowed == null) {
			allowed = MixinNeighbours.changing(TextureAtlas.class).isEmpty();
			gpuPreUploadAllowed = allowed;
		}
		return allowed;
	}

	public static void preCompositeIfEligible(SpriteLoader.Preparations prep) {
		preCompositeIfEligible(prep, null);
	}

	public static void preCompositeIfEligible(SpriteLoader.Preparations prep, Identifier atlasLocation) {
		if (prep == null || prep.regions() == null) {
			return;
		}
		int width = prep.width();
		int height = prep.height();
		if (prep.regions().size() < MIN_SPRITES && (long) width * height < MIN_PIXELS) {
			return;
		}
		int maxMip = prep.mipLevel();
		int mipCount = maxMip + 1;
		if (width <= 0 || height <= 0 || maxMip < 0) {
			return;
		}
		for (int level = 0; level <= maxMip; level++) {
			int mipW = width >> level;
			int mipH = height >> level;
			if (mipW <= 0 || mipH <= 0 || (long) mipW * mipH * 4L > Integer.MAX_VALUE) {
				return;
			}
		}

		List<SpriteBlitSpec> allSpecs = new ArrayList<>(prep.regions().size());
		List<SpriteBlitSpec> staticOnly = new ArrayList<>(prep.regions().size());
		List<TextureAtlasSprite> allSpritesList = new ArrayList<>(prep.regions().size());
		List<TextureAtlasSprite> animatedSpritesList = new ArrayList<>(Math.min(256, prep.regions().size()));

		for (TextureAtlasSprite sprite : prep.regions().values()) {
			allSpritesList.add(sprite);
			if (((TextureAtlasSpriteAccessor) sprite).warpthread$isAnimated()) {
				animatedSpritesList.add(sprite);
			}
			SpriteContents contents = sprite.contents();
			if (!contents.isAnimated()) {
				SpriteBlitSpec spec = new SpriteBlitSpec(sprite, 0, 0, false);
				allSpecs.add(spec);
				staticOnly.add(spec);
				continue;
			}
			// Sprites from mods can animate in their own way. Those are left to draw themselves.
			int[] frame0 = resolveFrame0Origin(contents, maxMip);
			if (frame0 != null) {
				SpriteBlitSpec spec = new SpriteBlitSpec(sprite, frame0[0], frame0[1], true);
				if (validateSpec(spec, width, height, maxMip, mipCount)) {
					allSpecs.add(spec);
				}
			}
		}

		if (allSpecs.isEmpty() || !validateSpecs(staticOnly, width, height, maxMip, mipCount)) {
			return;
		}

		Map<Identifier, TextureAtlasSprite> immutableRegions = Map.copyOf(prep.regions());

		NativeImage[] levels = new NativeImage[mipCount];
		try {
			for (int level = 0; level <= maxMip; level++) {
				int mipW = width >> level;
				int mipH = height >> level;
				int lvl = level;
				NativeImage composite = new NativeImage(NativeImage.Format.RGBA, mipW, mipH, false);
				levels[level] = composite;
				long basePtr = composite.getPointer();
				long rowBytes = (long) mipW * 4L;
				if (mipH >= 64) {
					int strips = Math.min(32, mipH);
					int rowsPerStrip = (mipH + strips - 1) / strips;
					IntStream.range(0, strips).parallel().forEach(s -> {
						int y0 = s * rowsPerStrip;
						int rows = Math.min(rowsPerStrip, mipH - y0);
						if (rows > 0) {
							MemoryUtil.memSet(basePtr + (long) y0 * rowBytes, 0, (long) rows * rowBytes);
						}
					});
				} else {
					MemoryUtil.memSet(basePtr, 0, rowBytes * mipH);
				}
				ByteBuffer dstBuf = MemoryUtil.memByteBuffer(basePtr, mipW * mipH * 4);
				IntStream.range(0, allSpecs.size()).parallel().forEach(GameLoader.eachIndex(i -> {
					SpriteBlitSpec spec = allSpecs.get(i);
					TextureAtlasSprite sprite = spec.sprite();
					SpriteContents contents = sprite.contents();
					NativeImage src = ((WarpThreadSpriteContentsBridge) contents).warpthread$getByMipLevel()[lvl];
					int sw = contents.width() >> lvl;
					int sh = contents.height() >> lvl;
					int pad = ((TextureAtlasSpriteAccessor) sprite).warpthread$getPadding() >> lvl;
					int dx = sprite.getX() >> lvl;
					int dy = sprite.getY() >> lvl;
					int sx = spec.srcX() >> lvl;
					int sy = spec.srcY() >> lvl;
					ByteBuffer srcBuf = MemoryUtil.memByteBuffer(src.getPointer(), src.getWidth() * src.getHeight() * 4);
					AtlasPixelCompositor.blitSubRectWithPadding(
						srcBuf, src.getWidth(), sx, sy, sw, sh,
						dstBuf, mipW, dx, dy, pad
					);
				}));
			}
			PreCompositedAtlas entry = new PreCompositedAtlas(
				levels,
				immutableRegions,
				allSpritesList,
				animatedSpritesList,
				width,
				height,
				maxMip,
				atlasLocation
			);
			PreCompositedAtlas previous;
			synchronized (PRE_COMPOSITED) {
				evictIfOverLimitLocked();
				previous = PRE_COMPOSITED.put(prep.regions(), entry);
			}
			if (previous != null) {
				previous.disposeUnused();
			}
			//? if <26.2 {
			/*// During initial resource reload, Render thread sits idle waiting for other prepare listeners.
			// Pre-allocate and DMA-upload the fresh unattached GpuTexture on Render thread right away.
			if (atlasLocation != null
				&& !WarpThreadRuntime.isBootCompleted()
				&& !SharedConstants.DEBUG_DUMP_TEXTURE_ATLAS
				&& canPreUploadToGpu()) {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					mc.execute(entry::preUploadOnRenderThread);
				}
			}
			*///?}
		} catch (Throwable t) {
			closeImages(levels);
			WarpThread.LOGGER.warn("[WarpThread] Background atlas pre-composite failed ({}); will composite on upload.",
				t.getMessage());
		}
	}

	private static int[] resolveFrame0Origin(SpriteContents contents, int maxMip) {
		Object animObj = ClientAtlasCacheBridge.getAnimatedTexture(contents);
		if (!(animObj instanceof AnimatedTextureAccessor anim)) {
			return null;
		}
		List<?> frames = anim.warpthread$getFrames();
		int rowSize = anim.warpthread$getFrameRowSize();
		if (frames == null || frames.isEmpty() || rowSize <= 0) {
			return null;
		}
		Object firstFrame = frames.get(0);
		if (!(firstFrame instanceof FrameInfoAccessor frameInfo)) {
			return null;
		}
		int firstIdx = frameInfo.warpthread$getIndex();
		if (firstIdx < 0) {
			return null;
		}
		int frameX = (firstIdx % rowSize) * contents.width();
		int frameY = (firstIdx / rowSize) * contents.height();
		if (frameX < 0 || frameY < 0) {
			return null;
		}
		if (!(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
			return null;
		}
		NativeImage[] mips = bridge.warpthread$getByMipLevel();
		if (mips == null || mips.length <= maxMip) {
			return null;
		}
		for (int level = 0; level <= maxMip; level++) {
			NativeImage src = mips[level];
			if (src == null || src.getPointer() == 0L || src.format() != NativeImage.Format.RGBA) {
				return null;
			}
			int sw = contents.width() >> level;
			int sh = contents.height() >> level;
			int sx = frameX >> level;
			int sy = frameY >> level;
			if (sw <= 0 || sh <= 0 || sx + sw > src.getWidth() || sy + sh > src.getHeight()) {
				return null;
			}
		}
		return new int[]{frameX, frameY};
	}

	private static boolean validateSpecs(
		List<SpriteBlitSpec> specs,
		int width,
		int height,
		int maxMip,
		int mipCount
	) {
		for (int i = 0; i < specs.size(); i++) {
			if (!validateSpec(specs.get(i), width, height, maxMip, mipCount)) {
				return false;
			}
		}
		return true;
	}

	private static boolean validateSpec(
		SpriteBlitSpec spec,
		int width,
		int height,
		int maxMip,
		int mipCount
	) {
		TextureAtlasSprite sprite = spec.sprite();
		SpriteContents contents = sprite.contents();
		if (!(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
			return false;
		}
		NativeImage[] mips = bridge.warpthread$getByMipLevel();
		if (mips == null || mips.length < mipCount) {
			return false;
		}
		int pad = ((TextureAtlasSpriteAccessor) sprite).warpthread$getPadding();
		for (int level = 0; level <= maxMip; level++) {
			NativeImage src = mips[level];
			if (src == null || src.getPointer() == 0L || src.format() != NativeImage.Format.RGBA) {
				return false;
			}
			int mipW = width >> level;
			int mipH = height >> level;
			int sw = contents.width() >> level;
			int sh = contents.height() >> level;
			int lpad = pad >> level;
			int dx = sprite.getX() >> level;
			int dy = sprite.getY() >> level;
			int sx = spec.srcX() >> level;
			int sy = spec.srcY() >> level;
			if (sw <= 0 || sh <= 0
				|| sx < 0 || sy < 0
				|| sx + sw > src.getWidth() || sy + sh > src.getHeight()
				|| dx < 0 || dy < 0 || lpad < 0
				|| dx + sw + lpad * 2 > mipW || dy + sh + lpad * 2 > mipH) {
				return false;
			}
		}
		return true;
	}

	public static PreCompositedAtlas take(SpriteLoader.Preparations prep) {
		if (prep == null || prep.regions() == null) {
			return null;
		}
		PreCompositedAtlas entry;
		synchronized (PRE_COMPOSITED) {
			entry = PRE_COMPOSITED.remove(prep.regions());
		}
		if (entry != null) {
			entry.taken = true;
		}
		return entry;
	}

	public static void closeImages(NativeImage[] images) {
		if (images == null) {
			return;
		}
		for (int i = 0; i < images.length; i++) {
			NativeImage img = images[i];
			images[i] = null;
			if (img != null && img.getPointer() != 0L) {
				try {
					img.close();
				} catch (Throwable ignored) {
					// Best-effort native buffer cleanup.
				}
			}
		}
	}

	private static void evictIfOverLimitLocked() {
		while (PRE_COMPOSITED.size() >= MAX_ENTRIES) {
			Iterator<Map.Entry<Map<Identifier, TextureAtlasSprite>, PreCompositedAtlas>> it =
				PRE_COMPOSITED.entrySet().iterator();
			if (!it.hasNext()) {
				break;
			}
			PreCompositedAtlas evicted = it.next().getValue();
			it.remove();
			evicted.disposeUnused();
		}
	}
}
