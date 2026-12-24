package shroototem.warpthread.mixin;

import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
//? if neoforge
//import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.StartupPhase;

@Mixin(Bootstrap.class)
public abstract class BootstrapMixin {
	@Inject(method = "bootStrap", at = @At("HEAD"))
	private static void warpthread$onBootstrapStart(CallbackInfo ci) {
		//? if neoforge
		//WarpThreadRuntime.initializePreLaunch();
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.MAIN_PRE_BOOTSTRAP);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.BOOTSTRAP);
		WarpThreadRuntime.startDfuWarmupIfEnabled();
		//? if fabric
		WarpThreadRuntime.startLayer2PreloadAsync();
	}

	@Inject(method = "bootStrap", at = @At("RETURN"))
	private static void warpthread$onBootstrapEnd(CallbackInfo ci) {
		WarpThreadRuntime.profiler().endPhaseOnce(StartupPhase.BOOTSTRAP);
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.POST_BOOTSTRAP_MAIN);
	}

	//? if neoforge {
	/*@Unique
	private static long warpthread$registriesBootstrapStart;

	@Inject(
		method = "bootStrap",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/core/registries/BuiltInRegistries;bootStrap()V",
			shift = At.Shift.BEFORE
		)
	)
	private static void warpthread$beforeRegistriesBootstrap(CallbackInfo ci) {
		warpthread$registriesBootstrapStart = System.nanoTime();
	}

	@Inject(
		method = "bootStrap",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/core/registries/BuiltInRegistries;bootStrap()V",
			shift = At.Shift.AFTER
		)
	)
	private static void warpthread$afterRegistriesBootstrap(CallbackInfo ci) {
		long start = warpthread$registriesBootstrapStart;
		warpthread$registriesBootstrapStart = 0L;
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("Bootstrap.BuiltInRegistries", ms);
			}
		}
	}
	*///?}
}
