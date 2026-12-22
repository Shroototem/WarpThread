package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.neoforged.bus.api.Event;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;

@Mixin(ClientHooks.class)
public abstract class ClientHooksMixin {
	@Unique
	private static final String TARGET_CLIENT_EXTENSIONS_INIT =
		"Lnet/neoforged/neoforge/client/extensions/common/ClientExtensionsManager;init()V";
	@Unique
	private static final String TARGET_MENU_SCREENS_INIT =
		"Lnet/minecraft/client/gui/screens/MenuScreens;init()V";
	@Unique
	private static final String TARGET_INIT_CLIENT_REGISTRIES =
		"Lnet/neoforged/neoforge/client/ClientHooks;initClientRegistries()V";
	@Unique
	private static final String TARGET_POST_EVENT =
		"Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V";

	// Slots: 0 = initClientHooks, 1 = onModelBake, 2 = initClientHooks sub-phase
	@Unique
	private static final ThreadLocal<long[]> WARPTHREAD$HOOK_TIMERS = ThreadLocal.withInitial(() -> new long[3]);

	@Unique
	private static void warpthread$endHookSubPhase(String name) {
		long start = WARPTHREAD$HOOK_TIMERS.get()[2];
		WARPTHREAD$HOOK_TIMERS.get()[2] = 0L;
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("ClientHooks." + name, ms);
			}
		}
	}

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

	@Inject(method = "initClientHooks", at = @At("HEAD"))
	private static void warpthread$beforeInitClientHooks(
		Minecraft mc,
		ReloadableResourceManager resourceManager,
		CallbackInfo ci
	) {
		WARPTHREAD$HOOK_TIMERS.get()[0] = System.nanoTime();
	}

	@Inject(method = "initClientHooks", at = @At("RETURN"))
	private static void warpthread$afterInitClientHooks(
		Minecraft mc,
		ReloadableResourceManager resourceManager,
		CallbackInfo ci
	) {
		long start = WARPTHREAD$HOOK_TIMERS.get()[0];
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("MC.initClientHooks", ms);
			}
			WARPTHREAD$HOOK_TIMERS.get()[0] = 0L;
		}
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_CLIENT_EXTENSIONS_INIT, shift = At.Shift.BEFORE))
	private static void warpthread$beforeClientExt(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		WARPTHREAD$HOOK_TIMERS.get()[2] = System.nanoTime();
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_CLIENT_EXTENSIONS_INIT, shift = At.Shift.AFTER))
	private static void warpthread$afterClientExt(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		warpthread$endHookSubPhase("ClientExtensions");
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_MENU_SCREENS_INIT, shift = At.Shift.BEFORE))
	private static void warpthread$beforeMenuScreens(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		WARPTHREAD$HOOK_TIMERS.get()[2] = System.nanoTime();
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_MENU_SCREENS_INIT, shift = At.Shift.AFTER))
	private static void warpthread$afterMenuScreens(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		warpthread$endHookSubPhase("MenuScreens");
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_INIT_CLIENT_REGISTRIES, shift = At.Shift.BEFORE))
	private static void warpthread$beforeClientRegs(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		WARPTHREAD$HOOK_TIMERS.get()[2] = System.nanoTime();
	}

	@Inject(method = "initClientHooks", at = @At(value = "INVOKE", target = TARGET_INIT_CLIENT_REGISTRIES, shift = At.Shift.AFTER))
	private static void warpthread$afterClientRegs(Minecraft mc, ReloadableResourceManager rm, CallbackInfo ci) {
		warpthread$endHookSubPhase("initClientRegistries");
	}

	@Redirect(
		method = "initClientHooks",
		at = @At(value = "INVOKE", target = TARGET_POST_EVENT)
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$dispatchClientHooksEvent(Event event) {
		long start = System.nanoTime();
		if (event instanceof EntityRenderersEvent.RegisterLayerDefinitions
			|| event instanceof EntityRenderersEvent.RegisterRenderers) {
			ParallelModEventDispatcher.postEventParallel("ClientHooks", (Event & IModBusEvent) event, false, true);
		} else {
			ModLoader.postEvent((Event & IModBusEvent) event);
		}
		double ms = (System.nanoTime() - start) / 1_000_000.0;
		if (ms >= 50.0) {
			WarpThreadRuntime.profiler().recordInitPhase("ClientHooks." + event.getClass().getSimpleName(), ms);
		}
	}

	@Inject(method = "onModelBake", at = @At("HEAD"))
	private static void warpthread$beforeOnModelBake(
		ModelManager modelManager,
		ModelBakery.BakingResult bakingResult,
		ModelBakery modelBakery,
		CallbackInfo ci
	) {
		WARPTHREAD$HOOK_TIMERS.get()[1] = System.nanoTime();
	}

	@Inject(method = "onModelBake", at = @At("RETURN"))
	private static void warpthread$afterOnModelBake(
		ModelManager modelManager,
		ModelBakery.BakingResult bakingResult,
		ModelBakery modelBakery,
		CallbackInfo ci
	) {
		long start = WARPTHREAD$HOOK_TIMERS.get()[1];
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("ModelEvent.BakingCompleted", ms);
			}
			WARPTHREAD$HOOK_TIMERS.get()[1] = 0L;
		}
	}
}
