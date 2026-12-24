package shroototem.warpthread.mixin;

import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(Bootstrap.class)
public abstract class BootstrapMixin {
	@Inject(method = "bootStrap", at = @At("HEAD"))
	private static void warpthread$onBootstrapStart(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.BOOTSTRAP);
		WarpThreadRuntime.startDfuWarmupIfEnabled();
		WarpThreadRuntime.startLayer2PreloadAsync();
	}

	@Inject(method = "bootStrap", at = @At("RETURN"))
	private static void warpthread$onBootstrapEnd(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.BOOTSTRAP);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
	}
}
