package shroototem.warpthread.mixin;

import net.minecraft.server.Bootstrap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(Bootstrap.class)
public abstract class BootstrapMixin {
	@Inject(method = "bootStrap", at = @At("HEAD"))
	private static void warpthread$onBootstrapStart(CallbackInfo ci) {
		//? if !fabric
		//WarpThreadRuntime.initializePreLaunch();
		WarpThreadRuntime.startDfuWarmupIfEnabled();
		//? if !neoforge
		WarpThreadRuntime.startLayer2PreloadAsync();
	}
}
