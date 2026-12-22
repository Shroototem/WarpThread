package shroototem.warpthread.layer2;

import java.util.List;

public final class AtlasCacheData {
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
		byte[][] mipLevelRgba
	) {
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
