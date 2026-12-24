package shroototem.warpthread.mixin;

import com.mojang.datafixers.DSL;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.util.datafix.DataFixers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(DataFixers.class)
public abstract class DataFixersMixin {
	@Inject(method = "optimize", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$deferStartupOptimize(
		Set<DSL.TypeReference> types,
		CallbackInfoReturnable<CompletableFuture<?>> cir
	) {
		if (WarpThreadRuntime.deferredDfu().shouldDefer(WarpThreadRuntime.layerState())
			&& types != null
			&& !types.isEmpty()) {
			WarpThreadRuntime.deferredDfu().deferTypes(types);
			cir.setReturnValue(CompletableFuture.completedFuture(null));
		}
	}
}
