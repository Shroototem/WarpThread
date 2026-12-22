package shroototem.warpthread.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheService;

@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	@Final
	private boolean fadeIn;

	@Shadow
	private long fadeOutStart;

	@Inject(method = "isReadyToFadeOut", at = @At("HEAD"), cancellable = true)
	private void warpthread$skipWaitBeforeFadeOut(CallbackInfoReturnable<Boolean> cir) {
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			cir.setReturnValue(Boolean.TRUE);
		}
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void warpthread$trimInitialFadeOutDelay(CallbackInfo ci) {
		if (!this.fadeIn && this.fadeOutStart > -1L && WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			if (this.minecraft != null && this.minecraft.gui != null && this.minecraft.gui.overlay() == (Object) this) {
				// Dismiss immediately after vanilla tick() has checked exceptions, called onFinish, and initialized screen.
				// Avoid setting fadeOutStart = Util.getMillis() - 3000L because GLFW time starts at 0 and can go < -1L.
				this.minecraft.gui.setOverlay(null);
				AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
				if (service != null) {
					service.recordOverlayBypass();
				}
			}
		}
	}
}
