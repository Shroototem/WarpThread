package shroototem.warpthread.mixin;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.block.state.properties.Property;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.StateNeighbors;

/** Has a low priority, so that a mod with its own way of storing the states takes this place over. */
@Mixin(value = StateDefinition.class, priority = 500)
public abstract class StateNeighborsMixin {
	@Redirect(
		method = "createMultiPropertyStates",
		at = @At(value = UnlessReplaced.INVOKE, target = "Ljava/util/Map;forEach(Ljava/util/function/BiConsumer;)V", remap = false),
		require = 0
	)
	private static <O, S extends StateHolder<O, S>> void warpthread$linkStatesByNumber(
		Map<List<Comparable<?>>, S> states,
		BiConsumer<List<Comparable<?>>, S> original,
		O owner,
		StateDefinition.Factory<O, S> factory,
		Map<String, Property<?>> propertiesByName
	) {
		if (!StateNeighbors.link(states, propertiesByName.values(),
			(state, neighbors) -> ((StateHolderInvoker) state).warpthread$initializeNeighbors(neighbors))) {
			states.forEach(original);
		}
	}
}
