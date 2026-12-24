package shroototem.warpthread.client.mixin;

import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
	//? if >=26.1 {
	@Inject(method = "extractRenderState", at = @At("HEAD"))
	//?} else {
	/*@Inject(method = "render", at = @At("HEAD"))
	*///?}
	private void warpthread$onTitleScreenRendered(CallbackInfo ci) {
		WarpThreadRuntime.onBootReady("Client Title Screen");
	}
}
