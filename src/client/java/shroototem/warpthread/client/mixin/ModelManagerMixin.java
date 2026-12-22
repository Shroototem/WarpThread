package shroototem.warpthread.client.mixin;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer4.LazyBlockStateModelMap;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(ModelManager.class)
public abstract class ModelManagerMixin {
	@Inject(method = "reload", at = @At("HEAD"))
	private void warpthread$onModelBakeStart(
		PreparableReloadListener.SharedState sharedState,
		Executor backgroundExecutor,
		PreparableReloadListener.PreparationBarrier barrier,
		Executor gameExecutor,
		CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.MODEL_BAKING);
	}

	@Inject(method = "reload", at = @At("RETURN"))
	private void warpthread$onModelBakeReturn(
		PreparableReloadListener.SharedState sharedState,
		Executor backgroundExecutor,
		PreparableReloadListener.PreparationBarrier barrier,
		Executor gameExecutor,
		CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		CompletableFuture<Void> future = cir.getReturnValue();
		if (future != null) {
			future.whenComplete((_, _) -> WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MODEL_BAKING));
		}
	}

	@Inject(method = "createBlockStateToModelDispatch", at = @At("HEAD"), cancellable = true)
	private static void warpthread$preserveLazyModelDispatch(
		Map<BlockState, BlockStateModel> blockStateModels,
		BlockStateModel missingModel,
		CallbackInfoReturnable<Map<BlockState, BlockStateModel>> cir
	) {
		if (blockStateModels instanceof LazyBlockStateModelMap lazyMap) {
			lazyMap.setMissingModel(missingModel);
			cir.setReturnValue(lazyMap);
		}
	}
}
