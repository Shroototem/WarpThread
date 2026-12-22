package shroototem.warpthread.client.mixin;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
	@Inject(
		method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
		at = @At("HEAD")
	)
	private void warpthread$onTitleScreenRendered(
		GuiGraphicsExtractor graphics,
		int mouseX,
		int mouseY,
		float partialTick,
		CallbackInfo ci
	) {
		WarpThreadRuntime.onBootReady("Client Title Screen");
	}
}
