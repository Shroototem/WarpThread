package shroototem.warpthread.client.layer4;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.world.level.block.state.BlockState;
import shroototem.warpthread.layer4.ModelBinaryCache;
import shroototem.warpthread.layer4.ModelCacheData;

public final class LazyBlockStateModelMap extends AbstractMap<BlockState, BlockStateModel> {
	private final Map<BlockState, BlockStateModel> eagerModels;
	private final Map<BlockState, BlockStateModel.UnbakedRoot> deferredUnbaked;
	private final ConcurrentHashMap<BlockState, BlockStateModel> resolvedCache = new ConcurrentHashMap<>();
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
		this.eagerModels = eagerModels;
		this.deferredUnbaked = deferredUnbaked;
		this.bakerFn = bakerFn;
		this.materialBaker = materialBaker;
		this.spriteGetter = spriteGetter;
		this.binaryCache = binaryCache;
	}

	public void setMissingModel(BlockStateModel missingModel) {
		this.missingModel = missingModel;
	}

	@Override
	public BlockStateModel get(Object key) {
		if (!(key instanceof BlockState state)) {
			return null;
		}
		BlockStateModel cached = this.resolvedCache.get(state);
		if (cached != null) {
			return cached;
		}
		BlockStateModel eager = this.eagerModels.get(state);
		if (eager != null) {
			return eager;
		}
		BlockStateModel.UnbakedRoot root = this.deferredUnbaked.get(state);
		if (root != null) {
			return this.resolvedCache.computeIfAbsent(state, s -> resolveOrBake(s, root));
		}
		return null;
	}

	@Override
	public BlockStateModel getOrDefault(Object key, BlockStateModel defaultValue) {
		BlockStateModel model = get(key);
		return model != null ? model : defaultValue;
	}

	@Override
	public boolean containsKey(Object key) {
		return key instanceof BlockState state
			&& (this.eagerModels.containsKey(state) || this.deferredUnbaked.containsKey(state));
	}

	@Override
	public int size() {
		return this.eagerModels.size() + this.deferredUnbaked.size();
	}

	@Override
	public boolean isEmpty() {
		return this.eagerModels.isEmpty() && this.deferredUnbaked.isEmpty();
	}

	@Override
	public Set<Entry<BlockState, BlockStateModel>> entrySet() {
		return new AbstractSet<>() {
			@Override
			public Iterator<Entry<BlockState, BlockStateModel>> iterator() {
				Set<BlockState> allKeys = new LinkedHashSet<>(size());
				allKeys.addAll(LazyBlockStateModelMap.this.eagerModels.keySet());
				allKeys.addAll(LazyBlockStateModelMap.this.deferredUnbaked.keySet());
				Iterator<BlockState> keyIt = allKeys.iterator();
				return new Iterator<>() {
					@Override
					public boolean hasNext() {
						return keyIt.hasNext();
					}

					@Override
					public Entry<BlockState, BlockStateModel> next() {
						BlockState state = keyIt.next();
						BlockStateModel model = get(state);
						return new AbstractMap.SimpleImmutableEntry<>(
							state, model != null ? model : LazyBlockStateModelMap.this.missingModel
						);
					}
				};
			}

			@Override
			public int size() {
				return LazyBlockStateModelMap.this.size();
			}
		};
	}

	private BlockStateModel resolveOrBake(BlockState state, BlockStateModel.UnbakedRoot root) {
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
			} catch (Throwable _) {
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
				} catch (Throwable _) {
					// Caching failure must never break model lookup.
				}
			}
		}
		return baked != null ? baked : this.missingModel;
	}
}
