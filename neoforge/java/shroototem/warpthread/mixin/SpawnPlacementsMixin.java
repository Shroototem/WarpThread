package shroototem.warpthread.mixin;

import net.minecraft.world.entity.SpawnPlacements;
import net.neoforged.bus.api.Event;
import net.neoforged.fml.event.IModBusEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.ParallelModEventDispatcher;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = SpawnPlacements.class, priority = 500)
public abstract class SpawnPlacementsMixin {
	@Redirect(
		method = "fireSpawnPlacementEvent",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/neoforged/fml/ModLoader;postEvent(Lnet/neoforged/bus/api/Event;)V"
		),
		require = 0
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void warpthread$parallelRegisterSpawnPlacements(Event event) {
		ParallelModEventDispatcher.postEventParallel("RegisterSpawnPlacements", (Event & IModBusEvent) event, false, false);
	}
}
