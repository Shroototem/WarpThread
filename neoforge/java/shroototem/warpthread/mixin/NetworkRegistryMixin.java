package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = NetworkRegistry.class, priority = 500)
public abstract class NetworkRegistryMixin {
	@Unique
	private static final Object WARPTHREAD$NET_LOCK = new Object();

	@WrapMethod(method = "register")
	private static <T extends CustomPacketPayload, B extends FriendlyByteBuf> void warpthread$syncRegister(
		CustomPacketPayload.Type<T> type,
		StreamCodec<? super B, T> codec,
		IPayloadHandler<T> serverHandler,
		//? if >=1.21.7
		IPayloadHandler<T> clientHandler,
		List<ConnectionProtocol> protocols,
		Optional<PacketFlow> flow,
		String version,
		boolean optional,
		Operation<Void> original
	) {
		synchronized (WARPTHREAD$NET_LOCK) {
			//? if >=1.21.7 {
			original.call(type, codec, serverHandler, clientHandler, protocols, flow, version, optional);
			//?} else
			//original.call(type, codec, serverHandler, protocols, flow, version, optional);
		}
	}

	//? if >=1.21.7 {
	@WrapMethod(method = "registerHandler")
	private static <T extends CustomPacketPayload> void warpthread$syncRegisterHandler(
		Map<ConnectionProtocol, Map<Identifier, IPayloadHandler<?>>> handlers,
		ConnectionProtocol protocol,
		PacketFlow flow,
		CustomPacketPayload.Type<T> type,
		IPayloadHandler<T> handler,
		Operation<Void> original
	) {
		synchronized (WARPTHREAD$NET_LOCK) {
			original.call(handlers, protocol, flow, type, handler);
		}
	}
	//?}

	@Redirect(
		method = "setup",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	private static void warpthread$parallelSetup(Event event) {
		ParallelModEventDispatcher.postEventParallel(
			"NetworkRegistry",
			(RegisterPayloadHandlersEvent) event,
			false,
			false
		);
	}
}
