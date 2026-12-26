package shroototem.warpthread.client.mixin;

import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import net.minecraft.client.gui.screens.MenuScreens;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = MenuScreens.class, priority = 500)
public abstract class MenuScreensMixin {
	@Redirect(
		method = "init",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	private static void warpthread$parallelInit(Event event) {
		ParallelModEventDispatcher.postEventParallel(
			"MenuScreens",
			(RegisterMenuScreensEvent) event,
			false,
			true
		);
	}
}
