package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.concurrent.Executor;
import net.neoforged.neoforge.internal.CommonModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(CommonModLoader.class)
public abstract class CommonModLoaderMixin {
	@WrapOperation(
		method = "begin",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;gatherAndInitializeMods(Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;)V"
		),
		require = 0
	)
	private static void warpthread$buildLongestChainFirst(
		Executor syncExecutor,
		Executor parallelExecutor,
		Runnable periodicTask,
		Operation<Void> original
	) {
		ModBuildOrder order = LoaderHooks.createModBuildOrder(parallelExecutor);
		if (order == null) {
			original.call(syncExecutor, parallelExecutor, periodicTask);
			return;
		}
		original.call(syncExecutor, order.executor(), order.startingWith(periodicTask));
		order.save();
	}

	@Inject(
		method = "begin",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;runInitTask(Ljava/lang/String;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;Ljava/lang/Runnable;)V",
			ordinal = 0
		),
		require = 0
	)
	private static void warpthread$beforeRegistryInit(CallbackInfo ci) {
		WarpThreadRuntime.startLayer2PreloadAsync();
	}
}
