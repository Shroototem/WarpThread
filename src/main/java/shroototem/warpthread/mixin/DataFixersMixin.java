package shroototem.warpthread.mixin;

import com.mojang.datafixers.DSL;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.util.datafix.DataFixers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(DataFixers.class)
public abstract class DataFixersMixin {
	//? if >=1.21 {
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
	//?} else {
	/*@ModifyArg(
		method = "createFixerUpper",
		at = @At(
			value = UnlessReplaced.INVOKE,
			//? if >=1.19.4 {
			target = "Lcom/mojang/datafixers/DataFixerBuilder;buildOptimized(Ljava/util/Set;Ljava/util/concurrent/Executor;)Lcom/mojang/datafixers/DataFixer;",
			//?} else
			//target = "Lcom/mojang/datafixers/DataFixerBuilder;build(Ljava/util/concurrent/Executor;)Lcom/mojang/datafixers/DataFixer;",
			remap = false
		),
		require = 0
	)
	private static Executor warpthread$holdStartupOptimize(Executor executor) {
		return WarpThreadRuntime.deferredDfu().shouldDefer(WarpThreadRuntime.layerState())
			? WarpThreadRuntime.deferredDfu().hold(executor)
			: executor;
	}
	*///?}
}
