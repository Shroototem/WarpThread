package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Map;
import net.neoforged.bus.api.Event;
import net.neoforged.neoforge.client.extensions.common.ClientExtensionsManager;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = ClientExtensionsManager.class, priority = 500)
public abstract class ClientExtensionsManagerMixin {
	@WrapMethod(method = "register")
	private static <T, E> void warpthread$syncRegister(
		E extensions,
		Map<T, E> target,
		T[] objects,
		Operation<Void> original
	) {
		synchronized (ClientExtensionsManager.class) {
			original.call(extensions, target, objects);
		}
	}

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
			"ClientExtensions",
			(RegisterClientExtensionsEvent) event,
			false,
			true
		);
	}
}
