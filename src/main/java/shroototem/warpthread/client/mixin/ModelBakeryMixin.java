package shroototem.warpthread.client.mixin;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.item.ClientItem;
import net.minecraft.client.renderer.item.ItemModel;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.sprite.MaterialBaker;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.resources.Identifier;
import net.minecraft.util.thread.ParallelMapTransform;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer4.ClientModelCacheBridge;
import shroototem.warpthread.client.layer4.LazyBlockStateModelMap;
import shroototem.warpthread.client.layer4.LazyItemModelMap;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.ModelBinaryCache;

@Mixin(value = ModelBakery.class, priority = 500)
public abstract class ModelBakeryMixin {
	@Shadow
	@Final
	private SpriteGetter sprites;

	@Unique
	private final ThreadLocal<MaterialBaker> warpthread$activeMaterialBaker = new ThreadLocal<>();

	@Inject(method = "bakeModels", at = @At("HEAD"))
	private void warpthread$captureMaterialBaker(
		MaterialBaker materialBaker,
		Executor executor,
		CallbackInfoReturnable<CompletableFuture<ModelBakery.BakingResult>> cir
	) {
		this.warpthread$activeMaterialBaker.set(materialBaker);
	}

	@Inject(method = "bakeModels", at = @At("RETURN"))
	private void warpthread$releaseMaterialBaker(
		MaterialBaker materialBaker,
		Executor executor,
		CallbackInfoReturnable<CompletableFuture<ModelBakery.BakingResult>> cir
	) {
		this.warpthread$activeMaterialBaker.remove();
	}

	@Redirect(
		method = "bakeModels",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/util/thread/ParallelMapTransform;schedule(Ljava/util/Map;Ljava/util/function/BiFunction;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
			ordinal = 0
		),
		require = 0
	)
	private CompletableFuture<Map<BlockState, BlockStateModel>> warpthread$lazyBakeBlockStateModels(
		Map<BlockState, BlockStateModel.UnbakedRoot> unbakedModels,
		BiFunction<BlockState, BlockStateModel.UnbakedRoot, BlockStateModel> bakerFn,
		Executor executor
	) {
		if (!WarpThreadRuntime.mayBakeModelsOnDemand(ModelBakery.class, ModelManager.class)) {
			return ParallelMapTransform.schedule(unbakedModels, bakerFn, executor);
		}
		Map<BlockState, BlockStateModel.UnbakedRoot> eager = new IdentityHashMap<>();
		Map<BlockState, BlockStateModel.UnbakedRoot> deferred = new IdentityHashMap<>();
		for (Map.Entry<BlockState, BlockStateModel.UnbakedRoot> entry : unbakedModels.entrySet()) {
			if (ClientModelCacheBridge.isStandardDeferrableRoot(entry.getValue())) {
				deferred.put(entry.getKey(), entry.getValue());
			} else {
				eager.put(entry.getKey(), entry.getValue());
			}
		}
		ModelBinaryCache cache = WarpThreadRuntime.modelBinaryCache();
		if (cache != null) {
			cache.recordPartitionStats(eager.size(), deferred.size());
		}
		if (deferred.isEmpty()) {
			return ParallelMapTransform.schedule(unbakedModels, bakerFn, executor);
		}
		MaterialBaker materialBaker = this.warpthread$activeMaterialBaker.get();
		return ParallelMapTransform.schedule(eager, bakerFn, executor)
			.thenApply(bakedEager -> new LazyBlockStateModelMap(
				bakedEager, deferred, bakerFn, materialBaker, this.sprites, cache
			));
	}

	@Redirect(
		method = "bakeModels",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/util/thread/ParallelMapTransform;schedule(Ljava/util/Map;Ljava/util/function/BiFunction;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;",
			ordinal = 1
		),
		require = 0
	)
	private CompletableFuture<Map<Identifier, ItemModel>> warpthread$lazyBakeItemModels(
		Map<Identifier, ClientItem> clientInfos,
		BiFunction<Identifier, ClientItem, ItemModel> bakerFn,
		Executor executor
	) {
		if (!WarpThreadRuntime.mayBakeModelsOnDemand(ModelBakery.class, ModelManager.class)) {
			return ParallelMapTransform.schedule(clientInfos, bakerFn, executor);
		}
		Map<Identifier, ClientItem> eager = new HashMap<>();
		Map<Identifier, ClientItem> deferred = new HashMap<>(clientInfos.size());
		for (Map.Entry<Identifier, ClientItem> entry : clientInfos.entrySet()) {
			if (LazyItemModelMap.isStandardDeferrableItem(entry.getValue())) {
				deferred.put(entry.getKey(), entry.getValue());
			} else {
				eager.put(entry.getKey(), entry.getValue());
			}
		}
		if (deferred.isEmpty()) {
			return ParallelMapTransform.schedule(clientInfos, bakerFn, executor);
		}
		return ParallelMapTransform.schedule(eager, bakerFn, executor)
			.thenApply(bakedEager -> new LazyItemModelMap(bakedEager, deferred, bakerFn));
	}
}
