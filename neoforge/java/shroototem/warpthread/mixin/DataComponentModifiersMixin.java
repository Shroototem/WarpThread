package shroototem.warpthread.mixin;

import net.neoforged.bus.api.Event;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.internal.DataComponentModifiers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = DataComponentModifiers.class, priority = 500)
public abstract class DataComponentModifiersMixin {
	@Redirect(
		method = "init",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$parallelModifyDefaultComponents(Event event) {
		ParallelModEventDispatcher.postEventParallel("ModifyDefaultComponents", (Event & IModBusEvent) event, false, false);
	}
}
