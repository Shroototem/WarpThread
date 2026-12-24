package shroototem.warpthread.mixin;

import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(ReloadableResourceManager.class)
public abstract class ReloadableResourceManagerMixin {
	@Inject(method = "createReload", at = @At("HEAD"))
	private void warpthread$onReloadStart(CallbackInfoReturnable<ReloadInstance> cir) {
		WarpThreadRuntime.onResourceReloadStarting();
	}
}
