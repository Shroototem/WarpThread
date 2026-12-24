package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(VoxelShape.class)
public interface VoxelShapeAccessor {
	@Accessor("shape")
	DiscreteVoxelShape warpthread$shape();

	@Invoker("getCoords")
	DoubleList warpthread$coords(Direction.Axis axis);
}
