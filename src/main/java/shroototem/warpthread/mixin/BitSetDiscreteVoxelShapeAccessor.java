package shroototem.warpthread.mixin;

import java.util.BitSet;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BitSetDiscreteVoxelShape.class)
public interface BitSetDiscreteVoxelShapeAccessor {
	@Accessor("storage")
	BitSet warpthread$getStorage();

	@Accessor("xMin")
	int warpthread$getXMin();

	@Accessor("xMin")
	void warpthread$setXMin(int value);

	@Accessor("yMin")
	int warpthread$getYMin();

	@Accessor("yMin")
	void warpthread$setYMin(int value);

	@Accessor("zMin")
	int warpthread$getZMin();

	@Accessor("zMin")
	void warpthread$setZMin(int value);

	@Accessor("xMax")
	int warpthread$getXMax();

	@Accessor("xMax")
	void warpthread$setXMax(int value);

	@Accessor("yMax")
	int warpthread$getYMax();

	@Accessor("yMax")
	void warpthread$setYMax(int value);

	@Accessor("zMax")
	int warpthread$getZMax();

	@Accessor("zMax")
	void warpthread$setZMax(int value);
}
