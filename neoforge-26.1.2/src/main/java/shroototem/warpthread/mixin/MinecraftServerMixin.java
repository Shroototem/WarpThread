package shroototem.warpthread.mixin;

import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
	@Inject(
		method = "runServer",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/MinecraftServer;buildServerStatus()Lnet/minecraft/network/protocol/status/ServerStatus;"
		)
	)
	private void warpthread$onDedicatedServerReady(CallbackInfo ci) {
		FMLLoader loader = FMLLoader.getCurrentOrNull();
		if (loader != null && loader.getDist() == Dist.DEDICATED_SERVER) {
			WarpThreadRuntime.onBootReady("Dedicated Server");
		}
	}
}
