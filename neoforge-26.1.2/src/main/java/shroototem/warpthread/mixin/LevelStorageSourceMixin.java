package shroototem.warpthread.mixin;

import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(LevelStorageSource.class)
public abstract class LevelStorageSourceMixin {
	@Inject(method = {"findLevelCandidates", "validateAndCreateAccess", "createAccess"}, at = @At("HEAD"))
	private void warpthread$triggerDeferredDfu(CallbackInfoReturnable<?> cir) {
		WarpThreadRuntime.triggerDeferredDfuIfNeeded();
	}
}
