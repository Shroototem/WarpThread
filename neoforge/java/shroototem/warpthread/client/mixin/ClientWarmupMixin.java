package shroototem.warpthread.client.mixin;

import net.neoforged.neoforge.internal.CommonModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.client.layer1.ClientWarmup;
import shroototem.warpthread.layer0.UnlessReplaced;

/** Starts the preparations once all mods are constructed and only the registries are left to fill. */
@Mixin(CommonModLoader.class)
public abstract class ClientWarmupMixin {
	@Inject(
		method = "begin",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;runInitTask(Ljava/lang/String;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;Ljava/lang/Runnable;)V",
			ordinal = 0
		),
		require = 0
	)
	private static void warpthread$prepareClient(CallbackInfo ci) {
		ClientWarmup.start();
	}
}
