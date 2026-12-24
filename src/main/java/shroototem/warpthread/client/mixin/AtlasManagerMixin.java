package shroototem.warpthread.client.mixin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(AtlasManager.class)
public abstract class AtlasManagerMixin {
	@Inject(method = "reload", at = @At("HEAD"))
	private void warpthread$onAtlasStitchStart(
		PreparableReloadListener.SharedState sharedState,
		Executor backgroundExecutor,
		PreparableReloadListener.PreparationBarrier barrier,
		Executor gameExecutor,
		CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.ATLAS_STITCHING);
	}

	@Inject(method = "reload", at = @At("RETURN"))
	private void warpthread$onAtlasStitchReturn(
		PreparableReloadListener.SharedState sharedState,
		Executor backgroundExecutor,
		PreparableReloadListener.PreparationBarrier barrier,
		Executor gameExecutor,
		CallbackInfoReturnable<CompletableFuture<Void>> cir
	) {
		CompletableFuture<Void> future = cir.getReturnValue();
		if (future != null) {
			future.whenComplete((_, _) -> WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.ATLAS_STITCHING));
		}
	}
}
