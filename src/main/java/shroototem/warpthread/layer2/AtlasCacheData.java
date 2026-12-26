package shroototem.warpthread.layer2;

import java.util.List;

public final class AtlasCacheData {
	public static final int GUI_SCALING_STRETCH = 0;
	public static final int GUI_SCALING_TILE = 1;
	public static final int GUI_SCALING_NINE_SLICE = 2;

	public record CachedGuiScaling(
		int kind,
		int width,
		int height,
		int left,
		int top,
		int right,
		int bottom,
		boolean stretchInner
	) {
		public static CachedGuiScaling stretch() {
			return new CachedGuiScaling(GUI_SCALING_STRETCH, 0, 0, 0, 0, 0, 0, false);
		}

		public static CachedGuiScaling tile(int width, int height) {
			return new CachedGuiScaling(GUI_SCALING_TILE, width, height, 0, 0, 0, 0, false);
		}

		public static CachedGuiScaling nineSlice(int width, int height, int left, int top, int right, int bottom, boolean stretchInner) {
			return new CachedGuiScaling(GUI_SCALING_NINE_SLICE, width, height, left, top, right, bottom, stretchInner);
		}
	}

	public record CachedAnimationData(
		int frameRowSize,
		boolean interpolateFrames,
		int[] frameIndices,
		int[] frameTimes
	) {
	}

	public record CachedSpriteData(
		String spriteId,
		int x,
		int y,
		int padding,
		int frameWidth,
		int frameHeight,
		int origWidth,
		int origHeight,
		boolean hasTransparent,
		boolean hasTranslucent,
		int mipmapStrategyOrdinal,
		float alphaCutoffBias,
		CachedAnimationData animation,
		CachedGuiScaling guiScaling,
		byte[][] mipLevelRgba
	) {
		public CachedSpriteData(
			String spriteId,
			int x,
			int y,
			int padding,
			int frameWidth,
			int frameHeight,
			int origWidth,
			int origHeight,
			boolean hasTransparent,
			boolean hasTranslucent,
			int mipmapStrategyOrdinal,
			float alphaCutoffBias,
			CachedAnimationData animation,
			byte[][] mipLevelRgba
		) {
			this(
				spriteId, x, y, padding, frameWidth, frameHeight, origWidth, origHeight,
				hasTransparent, hasTranslucent, mipmapStrategyOrdinal, alphaCutoffBias,
				animation, null, mipLevelRgba
			);
		}
	}

	public record CachedAtlasData(
		String atlasLocation,
		int atlasWidth,
		int atlasHeight,
		int finalMipLevel,
		int requestedMipLevel,
		int maxSupportedTextureSize,
		long packListHash,
		List<CachedSpriteData> sprites
	) {
	}

	private AtlasCacheData() {
	}
}
