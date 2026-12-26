package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.internal.CommonModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.ParallelConfigLoader;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = CommonModLoader.class, priority = 500)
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

	@Inject(method = "begin", at = @At("RETURN"), require = 0)
	private static void warpthread$afterBegin(CallbackInfo ci) {
		WarpThreadRuntime.startLayer2PreloadAsync();
	}

	@Redirect(
		method = "lambda$begin$1",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/config/ConfigTracker;loadConfigs(Lnet/neoforged/fml/config/ModConfig$Type;Ljava/nio/file/Path;)V"
		),
		require = 0
	)
	private static void warpthread$parallelLoadConfigs(
		ConfigTracker tracker,
		ModConfig.Type type,
		Path configBasePath
	) {
		ParallelConfigLoader.loadConfigsParallel(tracker, type, configBasePath);
	}
}
