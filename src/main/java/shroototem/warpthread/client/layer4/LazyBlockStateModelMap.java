package shroototem.warpthread.client.layer4;

import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.world.level.block.state.BlockState;
import shroototem.warpthread.layer4.ModelBinaryCache;
import shroototem.warpthread.layer4.ModelCacheData;
import shroototem.warpthread.layer4.OnDemandMap;

/** The baked block models. Plain ones are baked when first needed; other mods can still change any of them. */
public final class LazyBlockStateModelMap extends OnDemandMap<BlockState, BlockStateModel.UnbakedRoot, BlockStateModel> {
	private final BiFunction<BlockState, BlockStateModel.UnbakedRoot, BlockStateModel> bakerFn;
	private final MaterialBaker materialBaker;
	private final SpriteGetter spriteGetter;
	private final ModelBinaryCache binaryCache;
	private volatile BlockStateModel missingModel;

	public LazyBlockStateModelMap(
		Map<BlockState, BlockStateModel> eagerModels,
		Map<BlockState, BlockStateModel.UnbakedRoot> deferredUnbaked,
		BiFunction<BlockState, BlockStateModel.UnbakedRoot, BlockStateModel> bakerFn,
		MaterialBaker materialBaker,
		SpriteGetter spriteGetter,
		ModelBinaryCache binaryCache
	) {
		super(eagerModels, deferredUnbaked);
		this.bakerFn = bakerFn;
		this.materialBaker = materialBaker;
		this.spriteGetter = spriteGetter;
		this.binaryCache = binaryCache;
	}

	public void setMissingModel(BlockStateModel missingModel) {
		this.missingModel = missingModel;
	}

	@Override
	protected BlockStateModel make(BlockState state, BlockStateModel.UnbakedRoot root) {
		boolean binaryCacheable = this.binaryCache != null && ClientModelCacheBridge.isBinaryCacheableRoot(root);
		String stateKey = null;
		if (binaryCacheable) {
			try {
				stateKey = ClientModelCacheBridge.computeStateKey(state);
				Optional<ModelCacheData.CachedSimpleModelData> cached = this.binaryCache.get(stateKey);
				if (cached.isPresent()) {
					BlockStateModel reconstructed = ClientModelCacheBridge.tryReconstruct(
						cached.get(), this.materialBaker, this.spriteGetter
					);
					if (reconstructed != null) {
						this.binaryCache.recordReconstructSuccess();
						return reconstructed;
					}
					this.binaryCache.recordReconstructFailure();
				}
			} catch (Throwable ignored) {
				// Fall through to standard bake.
			}
		}

		BlockStateModel baked = this.bakerFn.apply(state, root);
		if (this.binaryCache != null) {
			this.binaryCache.recordLazyBake();
			if (binaryCacheable && stateKey != null && baked != null && !this.binaryCache.containsKey(stateKey)) {
				try {
					ClientModelCacheBridge.tryExtract(stateKey, baked)
						.ifPresent(this.binaryCache::recordAsync);
				} catch (Throwable ignored) {
					// Caching failure must never break model lookup.
				}
			}
		}
		return baked != null ? baked : this.missingModel;
	}
}
