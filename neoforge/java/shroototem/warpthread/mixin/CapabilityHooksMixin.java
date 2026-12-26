package shroototem.warpthread.mixin;

import net.neoforged.bus.api.Event;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.capabilities.CapabilityHooks;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

/**
 * Dispatches {@link RegisterCapabilitiesEvent} across mod-loading workers in dependency and priority order,
 * with per-capability synchronization in {@link RegisterCapabilitiesEventMixin}.
 */
@Mixin(value = CapabilityHooks.class, priority = 500)
public abstract class CapabilityHooksMixin {
	@Redirect(
		method = "init",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEventWrapContainerInModOrder(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$dispatchRegisterCapabilitiesParallel(Event event) {
		if (event instanceof RegisterCapabilitiesEvent) {
			ParallelModEventDispatcher.postEventParallel("CapabilityHooks", (Event & IModBusEvent) event, true, false);
		} else {
			ModLoader.postEventWrapContainerInModOrder((Event & IModBusEvent) event);
		}
	}
}
