package shroototem.warpthread.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(Minecraft.class)
public abstract class MinecraftClientMixin {
	@Inject(method = "<init>", at = @At("HEAD"))
	private static void warpthread$onMinecraftInitStart(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.MOD_INIT);
	}

	@Inject(
		method = "<init>",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/systems/RenderSystem;initBackendSystem()Lnet/minecraft/util/TimeSource$NanoTimeSource;"
		)
	)
	private void warpthread$onWindowGpuInitStart(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MOD_INIT);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
	}

	@Inject(
		method = "<init>",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/systems/RenderSystem;initRenderer(Lcom/mojang/blaze3d/systems/GpuDevice;)V",
			shift = At.Shift.AFTER
		)
	)
	private void warpthread$onWindowGpuInitEnd(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.WINDOW_GPU_INIT);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.CLIENT_SETUP);
	}

	@Inject(method = "onGameLoadFinished", at = @At("RETURN"), require = 0)
	private void warpthread$onGameLoaded(CallbackInfo ci) {
		WarpThreadRuntime.onGameLoaded(((Minecraft) (Object) this).gui.screen() instanceof TitleScreen);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void warpthread$onClientClose(CallbackInfo ci) {
		WarpThreadRuntime.shutdown();
	}
}
