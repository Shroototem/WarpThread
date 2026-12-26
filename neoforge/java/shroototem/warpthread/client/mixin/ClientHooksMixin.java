package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.Supplier;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.neoforged.bus.api.Event;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = ClientHooks.class, priority = 500)
public abstract class ClientHooksMixin {
	@WrapMethod(method = "registerLayerDefinition")
	private static void warpthread$syncRegisterLayerDefinition(
		ModelLayerLocation layerLocation,
		Supplier<LayerDefinition> supplier,
		Operation<Void> original
	) {
		synchronized (ClientHooks.class) {
			original.call(layerLocation, supplier);
		}
	}

	@Redirect(
		method = "initClientHooks",
		at = @At(value = UnlessReplaced.INVOKE, target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$dispatchClientHooksEvent(Event event) {
		if (event instanceof EntityRenderersEvent.RegisterLayerDefinitions
			|| event instanceof EntityRenderersEvent.RegisterRenderers
			|| event instanceof RegisterRenderStateModifiersEvent) {
			ParallelModEventDispatcher.postEventParallel("ClientHooks", (Event & IModBusEvent) event, false, true);
		} else {
			ModLoader.postEvent((Event & IModBusEvent) event);
		}
	}

	@Redirect(
		method = "onRegisterParticleProviders",
		at = @At(value = UnlessReplaced.INVOKE, target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$dispatchParticleProviders(Event event) {
		ParallelModEventDispatcher.postEventParallel("ParticleProviders", (Event & IModBusEvent) event, false, true);
	}
}
