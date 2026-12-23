package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.client.mixin.AnimatedTextureAccessor;
import shroototem.warpthread.client.mixin.FrameInfoAccessor;
import shroototem.warpthread.client.mixin.TextureAtlasSpriteAccessor;
import shroototem.warpthread.layer2.AtlasPixelCompositor;

public final class AtlasPreCompositeCache {
	/**
	 * @param animated the animated sprites whose first frame is already in the image, compared by identity
	 */
	public record PreCompositedAtlas(NativeImage[] levels, Set<TextureAtlasSprite> animated) {
	}

	private record SpriteBlitSpec(TextureAtlasSprite sprite, int srcX, int srcY, boolean animated) {
	}

	private static final int MIN_SPRITES = 1000;
	private static final int MAX_ENTRIES = 8;
	// Keyed by identity of Preparations.regions() so wrapped Preparations instances always match in O(1).
	private static final IdentityHashMap<Map<Identifier, TextureAtlasSprite>, PreCompositedAtlas> PRE_COMPOSITED =
		new IdentityHashMap<>();

	private AtlasPreCompositeCache() {
	}

	public static void preCompositeIfEligible(SpriteLoader.Preparations prep) {
		if (prep == null || prep.regions() == null || prep.regions().size() < MIN_SPRITES) {
			return;
		}
		int width = prep.width();
		int height = prep.height();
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
		Set<TextureAtlasSprite> animated = Collections.newSetFromMap(new IdentityHashMap<>());

		for (TextureAtlasSprite sprite : prep.regions().values()) {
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
				if (validateSpecs(List.of(spec), width, height, maxMip, mipCount)) {
					allSpecs.add(spec);
					animated.add(sprite);
				}
			}
		}

		if (allSpecs.isEmpty() || !validateSpecs(staticOnly, width, height, maxMip, mipCount)) {
			return;
		}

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
					IntStream.range(0, mipH).parallel().forEach(y ->
						MemoryUtil.memSet(basePtr + (long) y * rowBytes, 0, rowBytes)
					);
				} else {
					MemoryUtil.memSet(basePtr, 0, rowBytes * mipH);
				}
				ByteBuffer dstBuf = MemoryUtil.memByteBuffer(basePtr, mipW * mipH * 4);
				IntStream.range(0, allSpecs.size()).parallel().forEach(i -> {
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
				});
			}
			PreCompositedAtlas entry = new PreCompositedAtlas(levels, animated);
			PreCompositedAtlas previous;
			synchronized (PRE_COMPOSITED) {
				evictIfOverLimitLocked();
				previous = PRE_COMPOSITED.put(prep.regions(), entry);
			}
			if (previous != null) {
				closeImages(previous.levels());
			}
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
		// Ensure Frame-0 fits in every mip level when shifted.
		if (!(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
			return null;
		}
		NativeImage[] mips = bridge.warpthread$getByMipLevel();
		if (mips == null || mips.length <= maxMip) {
			return null;
		}
		for (int level = 0; level <= maxMip; level++) {
			NativeImage src = mips[level];
			if (src == null || src.isClosed() || src.format() != NativeImage.Format.RGBA) {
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
			SpriteBlitSpec spec = specs.get(i);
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
				if (src == null || src.isClosed() || src.format() != NativeImage.Format.RGBA) {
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
		}
		return true;
	}

	public static PreCompositedAtlas take(SpriteLoader.Preparations prep) {
		if (prep == null || prep.regions() == null) {
			return null;
		}
		synchronized (PRE_COMPOSITED) {
			return PRE_COMPOSITED.remove(prep.regions());
		}
	}

	public static void closeImages(NativeImage[] images) {
		if (images == null) {
			return;
		}
		for (NativeImage img : images) {
			if (img != null && !img.isClosed()) {
				try {
					img.close();
				} catch (Throwable _) {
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
			closeImages(evicted.levels());
		}
	}
}
