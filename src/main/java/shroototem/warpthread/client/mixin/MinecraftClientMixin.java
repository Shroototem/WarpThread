package shroototem.warpthread.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(Minecraft.class)
public abstract class MinecraftClientMixin {
	@Inject(method = "onGameLoadFinished", at = @At("RETURN"), require = 0)
	private void warpthread$onGameLoaded(CallbackInfo ci) {
		//? if >=26.2 {
		Object screen = ((Minecraft) (Object) this).gui.screen();
		//?} else {
		/*Object screen = ((Minecraft) (Object) this).screen;
		*///?}
		WarpThreadRuntime.onGameLoaded(screen instanceof TitleScreen);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void warpthread$onClientClose(CallbackInfo ci) {
		WarpThreadRuntime.shutdown();
	}
}
