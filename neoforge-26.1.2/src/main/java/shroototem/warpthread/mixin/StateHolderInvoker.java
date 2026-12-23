package shroototem.warpthread.mixin;

import net.minecraft.world.level.block.state.StateHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(StateHolder.class)
public interface StateHolderInvoker {
	@Invoker("initializeNeighbors")
	void warpthread$initializeNeighbors(Object[][] neighbors);
}
