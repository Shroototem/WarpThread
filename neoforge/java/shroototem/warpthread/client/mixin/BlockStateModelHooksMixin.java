package shroototem.warpthread.client.mixin;

import net.neoforged.bus.api.Event;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.model.block.BlockStateModelHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = BlockStateModelHooks.class, priority = 500)
public abstract class BlockStateModelHooksMixin {
	@Redirect(
		method = "init",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$parallelBlockStateModels(Event event) {
		ParallelModEventDispatcher.postEventParallel("BlockStateModels", (Event & IModBusEvent) event, false, true);
	}
}
