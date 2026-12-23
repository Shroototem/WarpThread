package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ArrayVoxelShape.class)
public interface ArrayVoxelShapeInvoker {
	@Invoker("<init>")
	static ArrayVoxelShape warpthread$create(DiscreteVoxelShape shape, DoubleList xs, DoubleList ys, DoubleList zs) {
		throw new AssertionError();
	}
}
