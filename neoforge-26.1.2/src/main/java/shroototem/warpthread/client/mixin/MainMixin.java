package shroototem.warpthread.client.mixin;

import com.mojang.datafixers.DSL;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.main.Main;
import net.minecraft.util.datafix.DataFixers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(Main.class)
public abstract class MainMixin {
	@Inject(method = "main", at = @At("HEAD"), require = 0)
	private static void warpthread$initializeOnMainStart(String[] args, CallbackInfo ci) {
		WarpThreadRuntime.initializePreLaunch();
	}

	@Redirect(
		method = "main",
		at = @At(
			value = "INVOKE",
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
}
