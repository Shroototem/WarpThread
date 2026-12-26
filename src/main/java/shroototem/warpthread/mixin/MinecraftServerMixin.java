package shroototem.warpthread.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
	@Inject(
		method = "runServer",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/server/MinecraftServer;buildServerStatus()Lnet/minecraft/network/protocol/status/ServerStatus;"
		),
		require = 0
	)
	private void warpthread$onDedicatedServerReady(CallbackInfo ci) {
		if (LoaderHooks.isDedicatedServer()) {
			WarpThreadRuntime.onBootReady("Dedicated Server");
		}
	}
}
