package shroototem.warpthread.mixin;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.util.Unit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(ReloadableResourceManager.class)
public abstract class ReloadableResourceManagerMixin {
	@Shadow
	@Final
	private PackType type;

	@Inject(method = "createReload", at = @At("HEAD"))
	private void warpthread$onReloadStart(
		Executor backgroundExecutor,
		Executor gameExecutor,
		CompletableFuture<Unit> waitingFor,
		List<PackResources> packs,
		CallbackInfoReturnable<ReloadInstance> cir
	) {
		WarpThreadRuntime.onResourceReloadStarting();
	}

	@Inject(
		method = "createReload",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/packs/resources/SimpleReloadInstance;create(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/List;Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;Ljava/util/concurrent/CompletableFuture;Z)Lnet/minecraft/server/packs/resources/ReloadInstance;"
		)
	)
	private void warpthread$onDiscoveryEnd(
		Executor backgroundExecutor,
		Executor gameExecutor,
		CompletableFuture<Unit> waitingFor,
		List<PackResources> packs,
		CallbackInfoReturnable<ReloadInstance> cir
	) {
		WarpThreadRuntime.onResourceDiscoveryFinished();
	}

	@Inject(method = "createReload", at = @At("RETURN"))
	private void warpthread$onReloadCreated(
		Executor backgroundExecutor,
		Executor gameExecutor,
		CompletableFuture<Unit> waitingFor,
		List<PackResources> packs,
		CallbackInfoReturnable<ReloadInstance> cir
	) {
		ReloadInstance instance = cir.getReturnValue();
		if (instance != null && instance.done() != null) {
			instance.done().whenComplete((_, _) -> WarpThreadRuntime.onResourceReloadFinished());
		}
	}
}
