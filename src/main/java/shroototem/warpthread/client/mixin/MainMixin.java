package shroototem.warpthread.client.mixin;

import com.mojang.datafixers.DSL;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.main.Main;
//? if fabric
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
//? if fabric
import shroototem.warpthread.client.layer1.ClientWarmup;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = Main.class, priority = 500)
public abstract class MainMixin {
	//? if fabric {
	@Inject(
		method = "main",
		at = @At(value = UnlessReplaced.INVOKE, target = "Lnet/minecraft/server/Bootstrap;bootStrap()V"),
		require = 0
	)
	private static void warpthread$prepareClient(String[] args, CallbackInfo ci) {
		// The preparations need this class as well, so it has to be ready before they start.
		Util.getMillis();
		ClientWarmup.start();
	}
	//?} else {
	/*@Inject(method = "main", at = @At("HEAD"), require = 0)
	private static void warpthread$initializeOnMainStart(String[] args, CallbackInfo ci) {
		WarpThreadRuntime.initializePreLaunch();
	}
	*///?}

	//? if >=1.21 {
	@Redirect(
		method = "main",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/util/datafix/DataFixers;optimize(Ljava/util/Set;)Ljava/util/concurrent/CompletableFuture;"
		),
		require = 0
	)
	private static CompletableFuture<?> warpthread$deferDfuAtMainCallSite(Set<DSL.TypeReference> types) {
		if (WarpThreadRuntime.deferredDfu().shouldDefer(WarpThreadRuntime.layerState())) {
			return WarpThreadRuntime.deferAndWarmDfuFromMain(types);
		}
		return DataFixers.optimize(types);
	}
	//?}
}
