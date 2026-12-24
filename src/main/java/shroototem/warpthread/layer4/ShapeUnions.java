package shroototem.warpthread.layer4;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.IndexMerger;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import shroototem.warpthread.mixin.ArrayVoxelShapeInvoker;
import shroototem.warpthread.mixin.CubeVoxelShapeInvoker;
import shroototem.warpthread.mixin.ShapesInvoker;
import shroototem.warpthread.mixin.VoxelShapeAccessor;

/** Connects {@link BoxUnion} with the running game. */
public final class ShapeUnions {
	/** Below this many boxes the game's own way is just as fast. */
	private static final int MIN_BOXES = 4;
	private static final LongAdder MERGED = new LongAdder();
	private static final BoxUnion.Access ACCESS = new BoxUnion.Access() {
		@Override
		public IndexMerger merger(int cost, DoubleList first, DoubleList second) {
			return ShapesInvoker.warpthread$createIndexMerger(cost, first, second, true, true);
		}

		@Override
		public DiscreteVoxelShape cells(VoxelShape shape) {
			return ((VoxelShapeAccessor) shape).warpthread$shape();
		}

		@Override
		public DoubleList coords(VoxelShape shape, Direction.Axis axis) {
			return ((VoxelShapeAccessor) shape).warpthread$coords(axis);
		}

		@Override
		public VoxelShape cube(DiscreteVoxelShape cells) {
			return CubeVoxelShapeInvoker.warpthread$create(cells);
		}

		@Override
		public VoxelShape array(DiscreteVoxelShape cells, DoubleList xs, DoubleList ys, DoubleList zs) {
			return ArrayVoxelShapeInvoker.warpthread$create(cells, xs, ys, zs);
		}
	};

	private ShapeUnions() {
	}

	/** What the game's loop in {@link VoxelShape#optimize()} makes of these boxes. */
	public static VoxelShape add(List<VoxelShape> boxes) {
		if (boxes.size() >= MIN_BOXES) {
			VoxelShape sum = null;
			try {
				sum = BoxUnion.add(boxes.toArray(VoxelShape[]::new), boxes.size(), ACCESS);
			} catch (RuntimeException ignored) {
				// The game's own way below decides what happens with these boxes.
			}
			if (sum != null) {
				MERGED.increment();
				return sum;
			}
		}
		VoxelShape result = Shapes.empty();
		for (VoxelShape box : boxes) {
			result = Shapes.joinUnoptimized(result, box, BooleanOp.OR);
		}
		return result;
	}

	public static long merged() {
		return MERGED.sum();
	}
}
