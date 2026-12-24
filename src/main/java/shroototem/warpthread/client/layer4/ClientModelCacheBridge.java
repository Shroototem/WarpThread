package shroototem.warpthread.client.layer4;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.WeightedVariants;
import net.minecraft.client.renderer.block.dispatch.multipart.MultiPartModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelDebugName;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
//? if neoforge {
/*import net.neoforged.neoforge.client.model.quad.BakedColors;
import net.neoforged.neoforge.client.model.quad.BakedNormals;
*///?}
import org.joml.Vector3f;
import org.joml.Vector3fc;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.client.mixin.SimpleCachedUnbakedRootAccessor;
import shroototem.warpthread.client.mixin.SingleVariantAccessor;
import shroototem.warpthread.layer4.ModelCacheData;

public final class ClientModelCacheBridge {
	private static final Direction[] DIRECTIONS = Direction.values();
	private static final ChunkSectionLayer[] CHUNK_LAYERS = ChunkSectionLayer.values();
	private static final ConcurrentHashMap<Block, Map<BlockState, String>> STATE_KEY_CACHE = new ConcurrentHashMap<>();
	private static final AtomicBoolean LOGGED_RECONSTRUCT_FAILURE = new AtomicBoolean(false);
	private static final ModelDebugName WARPTHREAD_DEBUG_NAME = () -> "warpthread:model_cache";
	private static final Material PROBE_MATERIAL = new Material(MissingTextureAtlasSprite.getLocation(), false);

	private ClientModelCacheBridge() {
	}

	public static boolean isStandardDeferrableRoot(BlockStateModel.UnbakedRoot root) {
		if (root == null) {
			return false;
		}
		if (root.getClass() == MultiPartModel.Unbaked.class) {
			return true;
		}
		if (root.getClass() != BlockStateModel.SimpleCachedUnbakedRoot.class) {
			return false;
		}
		BlockStateModel.Unbaked contents = ((SimpleCachedUnbakedRootAccessor) root).warpthread$getContents();
		return contents instanceof SingleVariant.Unbaked || contents instanceof WeightedVariants.Unbaked;
	}

	public static boolean isBinaryCacheableRoot(BlockStateModel.UnbakedRoot root) {
		if (root == null || root.getClass() != BlockStateModel.SimpleCachedUnbakedRoot.class) {
			return false;
		}
		BlockStateModel.Unbaked contents = ((SimpleCachedUnbakedRootAccessor) root).warpthread$getContents();
		return contents instanceof SingleVariant.Unbaked;
	}

	public static String computeStateKey(BlockState state) {
		Block block = state.getBlock();
		Map<BlockState, String> blockMap = STATE_KEY_CACHE.computeIfAbsent(block, b -> {
			Identifier blockId = BuiltInRegistries.BLOCK.getKey(b);
			String prefix = blockId.toString() + "#";
			List<BlockState> states = b.getStateDefinition().getPossibleStates();
			IdentityHashMap<BlockState, String> map = new IdentityHashMap<>(states.size());
			for (int i = 0; i < states.size(); i++) {
				map.put(states.get(i), prefix + i);
			}
			return map;
		});
		String cached = blockMap.get(state);
		if (cached != null) {
			return cached;
		}
		Identifier blockId = BuiltInRegistries.BLOCK.getKey(block);
		return blockId.toString() + "#" + block.getStateDefinition().getPossibleStates().indexOf(state);
	}

	public static BlockStateModel tryReconstruct(
		ModelCacheData.CachedSimpleModelData data,
		MaterialBaker materialBaker,
		SpriteGetter fallbackSprites
	) {
		if (data == null || (materialBaker == null && fallbackSprites == null)) {
			return null;
		}
		try {
			Identifier bakerAtlas = null;
			TextureAtlasSprite missingSprite = null;
			if (materialBaker != null) {
				//? if >=26.2 {
				Material.Baked missingProbe = materialBaker.replacementForMissingMaterial(PROBE_MATERIAL);
				//?} else {
				/*Material.Baked missingProbe = materialBaker.get(PROBE_MATERIAL, WARPTHREAD_DEBUG_NAME);
				*///?}
				if (missingProbe != null && missingProbe.sprite() != null) {
					missingSprite = missingProbe.sprite();
					bakerAtlas = missingSprite.atlasLocation();
				}
			}

			TextureAtlasSprite particleSprite = resolveSprite(
				data.particleAtlasId(),
				data.particleTextureId(),
				data.particleForceTranslucent(),
				materialBaker,
				bakerAtlas,
				missingSprite,
				fallbackSprites
			);
			if (particleSprite == null) {
				logReconstructFailureOnce(data.stateKey(), "particle sprite null or missing");
				return null;
			}
			Material.Baked particleMat = new Material.Baked(particleSprite, data.particleForceTranslucent());

			QuadCollection.Builder builder = new QuadCollection.Builder();
			for (ModelCacheData.CachedQuadData q : data.quads()) {
				int dirOrd = q.directionOrdinal() & 0xFF;
				int layerOrd = q.chunkLayerOrdinal() & 0xFF;
				if (dirOrd >= DIRECTIONS.length || layerOrd >= CHUNK_LAYERS.length) {
					logReconstructFailureOnce(data.stateKey(), "invalid direction/layer ordinal");
					return null;
				}
				TextureAtlasSprite quadSprite = resolveSprite(
					q.spriteAtlasId(),
					q.spriteTextureId(),
					false,
					materialBaker,
					bakerAtlas,
					missingSprite,
					fallbackSprites
				);
				RenderType renderType = resolveRenderType(q.itemRenderTypeId());
				if (quadSprite == null || renderType == null) {
					logReconstructFailureOnce(data.stateKey(), "quad sprite or renderType null");
					return null;
				}
				BakedQuad.MaterialInfo matInfo = new BakedQuad.MaterialInfo(
					quadSprite,
					CHUNK_LAYERS[layerOrd],
					renderType,
					q.tintIndex(),
					q.shade(),
					q.lightEmission()
				);
				BakedQuad quad = new BakedQuad(
					new Vector3f(q.p0x(), q.p0y(), q.p0z()),
					new Vector3f(q.p1x(), q.p1y(), q.p1z()),
					new Vector3f(q.p2x(), q.p2y(), q.p2z()),
					new Vector3f(q.p3x(), q.p3y(), q.p3z()),
					q.uv0(), q.uv1(), q.uv2(), q.uv3(),
					DIRECTIONS[dirOrd],
					matInfo
				);
				if (q.cullFaceOrdinal() < 0) {
					builder.addUnculledFace(quad);
				} else {
					int cullOrd = q.cullFaceOrdinal() & 0xFF;
					if (cullOrd >= DIRECTIONS.length) {
						logReconstructFailureOnce(data.stateKey(), "invalid cullFace ordinal");
						return null;
					}
					builder.addCulledFace(DIRECTIONS[cullOrd], quad);
				}
			}
			return new SingleVariant(new SimpleModelWrapper(builder.build(), data.useAmbientOcclusion(), particleMat));
		} catch (Throwable t) {
			logReconstructFailureOnce(data.stateKey(), t.getClass().getSimpleName() + ": " + t.getMessage());
			return null;
		}
	}

	private static TextureAtlasSprite resolveSprite(
		String atlasStr,
		String texStr,
		boolean forceTranslucent,
		MaterialBaker materialBaker,
		Identifier bakerAtlas,
		TextureAtlasSprite missingSprite,
		SpriteGetter fallbackSprites
	) {
		Identifier atlasId = Identifier.parse(atlasStr);
		Identifier texId = Identifier.parse(texStr);
		if (materialBaker != null && atlasId.equals(bakerAtlas)) {
			Material mat = new Material(texId, forceTranslucent);
			Material.Baked baked = materialBaker.get(mat, WARPTHREAD_DEBUG_NAME);
			if (baked == null || baked.sprite() == null) {
				return null;
			}
			//? if >=26.2 {
			Material.Baked missing = materialBaker.replacementForMissingMaterial(mat);
			missingSprite = missing != null ? missing.sprite() : null;
			//?}
			if (!MissingTextureAtlasSprite.getLocation().equals(texId)
				&& missingSprite != null
				&& baked.sprite() == missingSprite) {
				return null;
			}
			return baked.sprite();
		}
		if (fallbackSprites != null) {
			try {
				return fallbackSprites.get(new SpriteId(atlasId, texId));
			} catch (Throwable ignored) {
				return null;
			}
		}
		return null;
	}

	private static void logReconstructFailureOnce(String stateKey, String reason) {
		if (LOGGED_RECONSTRUCT_FAILURE.compareAndSet(false, true)) {
			WarpThread.LOGGER.info("[WarpThread] Model cache reconstruct fallback on {} ({}); subsequent fallbacks suppressed.",
				stateKey, reason);
		}
	}

	public static Optional<ModelCacheData.CachedSimpleModelData> tryExtract(String stateKey, BlockStateModel model) {
		if (model == null || model.getClass() != SingleVariant.class) {
			return Optional.empty();
		}
		BlockStateModelPart part = ((SingleVariantAccessor) model).warpthread$getModel();
		if (!(part instanceof SimpleModelWrapper wrapper)) {
			return Optional.empty();
		}
		Material.Baked particle = wrapper.particleMaterial();
		if (particle == null || particle.sprite() == null) {
			return Optional.empty();
		}
		Identifier particleAtlas = particle.sprite().atlasLocation();
		Identifier particleTex = particle.sprite().contents().name();
		if (particleAtlas == null || particleTex == null) {
			return Optional.empty();
		}

		QuadCollection quads = wrapper.quads();
		List<ModelCacheData.CachedQuadData> cachedQuads = new ArrayList<>();
		if (!appendQuads(cachedQuads, quads.getQuads(null), (byte) -1)) {
			return Optional.empty();
		}
		for (Direction dir : DIRECTIONS) {
			if (!appendQuads(cachedQuads, quads.getQuads(dir), (byte) dir.ordinal())) {
				return Optional.empty();
			}
		}
		return Optional.of(new ModelCacheData.CachedSimpleModelData(
			stateKey,
			wrapper.useAmbientOcclusion(),
			particleAtlas.toString(),
			particleTex.toString(),
			particle.forceTranslucent(),
			cachedQuads
		));
	}

	private static boolean appendQuads(
		List<ModelCacheData.CachedQuadData> out,
		List<BakedQuad> quads,
		byte cullFaceOrdinal
	) {
		for (BakedQuad quad : quads) {
			BakedQuad.MaterialInfo mat = quad.materialInfo();
			//? if neoforge {
			/*if (quad.bakedNormals() != BakedNormals.UNSPECIFIED || quad.bakedColors() != BakedColors.DEFAULT
				|| !mat.ambientOcclusion()) {
				return false;
			}
			*///?}
			byte renderTypeId = identifyRenderType(mat.itemRenderType());
			if (renderTypeId < 0 || mat.sprite() == null) {
				return false;
			}
			Identifier spriteAtlas = mat.sprite().atlasLocation();
			Identifier spriteTex = mat.sprite().contents().name();
			if (spriteAtlas == null || spriteTex == null) {
				return false;
			}
			Vector3fc p0 = quad.position0();
			Vector3fc p1 = quad.position1();
			Vector3fc p2 = quad.position2();
			Vector3fc p3 = quad.position3();
			out.add(new ModelCacheData.CachedQuadData(
				p0.x(), p0.y(), p0.z(),
				p1.x(), p1.y(), p1.z(),
				p2.x(), p2.y(), p2.z(),
				p3.x(), p3.y(), p3.z(),
				quad.packedUV0(), quad.packedUV1(), quad.packedUV2(), quad.packedUV3(),
				(byte) quad.direction().ordinal(),
				cullFaceOrdinal,
				spriteAtlas.toString(),
				spriteTex.toString(),
				(byte) mat.layer().ordinal(),
				renderTypeId,
				mat.tintIndex(),
				mat.shade(),
				mat.lightEmission()
			));
		}
		return true;
	}

	private static byte identifyRenderType(RenderType renderType) {
		if (renderType == Sheets.translucentBlockItemSheet()) {
			return ModelCacheData.RENDER_TYPE_TRANSLUCENT_BLOCK_ITEM;
		}
		if (renderType == Sheets.cutoutBlockItemSheet()) {
			return ModelCacheData.RENDER_TYPE_CUTOUT_BLOCK_ITEM;
		}
		if (renderType == Sheets.translucentItemSheet()) {
			return ModelCacheData.RENDER_TYPE_TRANSLUCENT_ITEM;
		}
		if (renderType == Sheets.cutoutItemSheet()) {
			return ModelCacheData.RENDER_TYPE_CUTOUT_ITEM;
		}
		return -1;
	}

	private static RenderType resolveRenderType(byte renderTypeId) {
		return switch (renderTypeId) {
			case ModelCacheData.RENDER_TYPE_TRANSLUCENT_BLOCK_ITEM -> Sheets.translucentBlockItemSheet();
			case ModelCacheData.RENDER_TYPE_CUTOUT_BLOCK_ITEM -> Sheets.cutoutBlockItemSheet();
			case ModelCacheData.RENDER_TYPE_TRANSLUCENT_ITEM -> Sheets.translucentItemSheet();
			case ModelCacheData.RENDER_TYPE_CUTOUT_ITEM -> Sheets.cutoutItemSheet();
			default -> null;
		};
	}
}
