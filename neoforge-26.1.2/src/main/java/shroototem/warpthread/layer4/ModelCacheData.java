package shroototem.warpthread.layer4;

import java.util.List;

public final class ModelCacheData {
	public record CachedQuadData(
		float p0x, float p0y, float p0z,
		float p1x, float p1y, float p1z,
		float p2x, float p2y, float p2z,
		float p3x, float p3y, float p3z,
		long uv0, long uv1, long uv2, long uv3,
		byte directionOrdinal,
		byte cullFaceOrdinal,
		String spriteAtlasId,
		String spriteTextureId,
		byte chunkLayerOrdinal,
		byte itemRenderTypeId,
		int tintIndex,
		boolean shade,
		int lightEmission
	) {
	}

	public record CachedSimpleModelData(
		String stateKey,
		boolean useAmbientOcclusion,
		String particleAtlasId,
		String particleTextureId,
		boolean particleForceTranslucent,
		List<CachedQuadData> quads
	) {
	}

	public static final byte RENDER_TYPE_TRANSLUCENT_BLOCK_ITEM = 0;
	public static final byte RENDER_TYPE_CUTOUT_BLOCK_ITEM = 1;
	public static final byte RENDER_TYPE_TRANSLUCENT_ITEM = 2;
	public static final byte RENDER_TYPE_CUTOUT_ITEM = 3;

	private ModelCacheData() {
	}
}
