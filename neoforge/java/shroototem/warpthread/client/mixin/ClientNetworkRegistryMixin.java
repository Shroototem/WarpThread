package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.client.network.registration.ClientNetworkRegistry;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.HandlerThread;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = ClientNetworkRegistry.class, priority = 500)
public abstract class ClientNetworkRegistryMixin {
	@WrapMethod(method = "register")
	private static <T extends CustomPacketPayload> void warpthread$syncClientRegister(
		CustomPacketPayload.Type<T> type,
		HandlerThread thread,
		IPayloadHandler<T> handler,
		Operation<Void> original
	) {
		synchronized (ClientNetworkRegistry.class) {
			original.call(type, thread, handler);
		}
	}

	@Redirect(
		method = "setup",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	private static void warpthread$parallelClientSetup(Event event) {
		ParallelModEventDispatcher.postEventParallel(
			"ClientNetworkRegistry",
			(RegisterClientPayloadHandlersEvent) event,
			false,
			false
		);
	}
}
