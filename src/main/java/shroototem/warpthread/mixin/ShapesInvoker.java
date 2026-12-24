package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.phys.shapes.IndexMerger;
import net.minecraft.world.phys.shapes.Shapes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Shapes.class)
public interface ShapesInvoker {
	@Invoker("createIndexMerger")
	static IndexMerger warpthread$createIndexMerger(
		int cost, DoubleList first, DoubleList second, boolean firstOnlyMatters, boolean secondOnlyMatters
	) {
		throw new AssertionError();
	}
}
