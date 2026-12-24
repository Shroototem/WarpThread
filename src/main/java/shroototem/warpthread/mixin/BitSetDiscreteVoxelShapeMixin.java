package shroototem.warpthread.mixin;

import java.util.BitSet;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.IndexMerger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer4.VoxelJoin;

@Mixin(BitSetDiscreteVoxelShape.class)
public abstract class BitSetDiscreteVoxelShapeMixin {
	@Shadow
	@Final
	private BitSet storage;

	@Shadow
	private int xMin;

	@Shadow
	private int yMin;

	@Shadow
	private int zMin;

	@Shadow
	private int xMax;

	@Shadow
	private int yMax;

	@Shadow
	private int zMax;

	/** Other kinds of shapes, such as slices or ones from mods, still go through the game's own code. */
	@Inject(method = "join", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$joinWithoutCallbacks(
		DiscreteVoxelShape first,
		DiscreteVoxelShape second,
		IndexMerger xMerger,
		IndexMerger yMerger,
		IndexMerger zMerger,
		BooleanOp op,
		CallbackInfoReturnable<BitSetDiscreteVoxelShape> cir
	) {
		if (first.getClass() != BitSetDiscreteVoxelShape.class || second.getClass() != BitSetDiscreteVoxelShape.class) {
			return;
		}
		BitSetDiscreteVoxelShape shape = new BitSetDiscreteVoxelShape(xMerger.size() - 1, yMerger.size() - 1, zMerger.size() - 1);
		BitSetDiscreteVoxelShapeMixin result = (BitSetDiscreteVoxelShapeMixin) (Object) shape;
		VoxelJoin.Bounds bounds = VoxelJoin.join(warpthread$cells(first), warpthread$cells(second), xMerger, yMerger, zMerger, op, result.storage);
		result.xMin = bounds.xMin;
		result.yMin = bounds.yMin;
		result.zMin = bounds.zMin;
		// The game adds one here as well, including the overflow for an empty result.
		result.xMax = bounds.xMax + 1;
		result.yMax = bounds.yMax + 1;
		result.zMax = bounds.zMax + 1;
		cir.setReturnValue(shape);
	}

	@Unique
	private static VoxelJoin.Cells warpthread$cells(DiscreteVoxelShape shape) {
		return new VoxelJoin.Cells(((BitSetDiscreteVoxelShapeMixin) (Object) shape).storage,
			shape.getXSize(), shape.getYSize(), shape.getZSize());
	}
}
