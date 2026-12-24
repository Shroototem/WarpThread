package shroototem.warpthread.layer4;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.Arrays;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.CubeVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteCubeMerger;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.IndexMerger;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Adds up boxes to one block shape, with the same result as the game's own code. The game builds a complete
 * new shape for every box it adds. This only merges the coordinates box by box, with the game's own mergers,
 * keeps track of where each box lies between them, and fills the cells once at the end.
 */
public final class BoxUnion {
	/** The parts of the game's shape classes that are not public. */
	public interface Access {
		/** The game's choice of merger for joining two shapes with OR. */
		IndexMerger merger(int cost, DoubleList first, DoubleList second);

		DiscreteVoxelShape cells(VoxelShape shape);

		DoubleList coords(VoxelShape shape, Direction.Axis axis);

		VoxelShape cube(DiscreteVoxelShape cells);

		VoxelShape array(DiscreteVoxelShape cells, DoubleList xs, DoubleList ys, DoubleList zs);
	}

	/** One direction: the merged coordinates, and the first and last cell (exclusive) of each box between them. */
	private static final class Side {
		private final Direction.Axis axis;
		private final int[] from;
		private final int[] to;
		private DoubleList coords;
		private IndexMerger merger;
		private int cells;

		private Side(Direction.Axis axis, int boxes) {
			this.axis = axis;
			this.from = new int[boxes];
			this.to = new int[boxes];
		}

		private void start(VoxelShape box, DiscreteVoxelShape boxCells, Access access) {
			this.coords = access.coords(box, this.axis);
			this.cells = this.coords.size() - 1;
			this.from[0] = boxCells.firstFull(this.axis);
			this.to[0] = boxCells.lastFull(this.axis);
		}

		/** Returns false if a box would vanish, which the game's code has to sort out. */
		private boolean add(int index, VoxelShape box, DiscreteVoxelShape boxCells, int cost, Access access) {
			DoubleList added = access.coords(box, this.axis);
			this.merger = access.merger(cost, this.coords, added);
			int size = this.merger.size() - 1;
			Starts old = new Starts(this.cells);
			Starts fresh = new Starts(added.size() - 1);
			this.merger.forMergedIndexes((first, second, result) -> {
				old.next(first, result);
				fresh.next(second, result);
				return true;
			});
			old.finish(size);
			fresh.finish(size);
			if (old.unordered || fresh.unordered) {
				return false;
			}
			for (int i = 0; i < index; i++) {
				this.from[i] = old.starts[this.from[i]];
				this.to[i] = old.starts[this.to[i]];
				if (this.from[i] >= this.to[i]) {
					return false;
				}
			}
			this.from[index] = fresh.starts[boxCells.firstFull(this.axis)];
			this.to[index] = fresh.starts[boxCells.lastFull(this.axis)];
			this.coords = this.merger.getList();
			this.cells = size;
			return this.from[index] < this.to[index];
		}
	}

	/** For every coordinate of a shape before the merge, the first cell after the merge that is not below it. */
	private static final class Starts {
		private final int[] starts;
		private int filled;
		private int last = -1;
		private boolean unordered;

		private Starts(int cells) {
			this.starts = new int[cells + 1];
		}

		private void next(int index, int result) {
			this.unordered |= index < this.last;
			this.last = index;
			while (this.filled <= index && this.filled < this.starts.length) {
				this.starts[this.filled++] = result;
			}
		}

		private void finish(int size) {
			Arrays.fill(this.starts, this.filled, this.starts.length, size);
		}
	}

	private BoxUnion() {
	}

	/**
	 * Adds up the first {@code count} boxes in their order.
	 *
	 * @return the shape, or null if the game's own code has to do it
	 */
	public static VoxelShape add(VoxelShape[] boxes, int count, Access access) {
		if (count < 2) {
			return null;
		}
		Side x = new Side(Direction.Axis.X, count);
		Side y = new Side(Direction.Axis.Y, count);
		Side z = new Side(Direction.Axis.Z, count);
		for (int i = 0; i < count; i++) {
			DiscreteVoxelShape cells = access.cells(boxes[i]);
			if (!isPlainBox(boxes[i], cells)) {
				return null;
			}
			if (i == 0) {
				x.start(boxes[0], cells, access);
				y.start(boxes[0], cells, access);
				z.start(boxes[0], cells, access);
			} else if (boxes[i] == boxes[i - 1]
				|| !x.add(i, boxes[i], cells, 1, access)
				|| !y.add(i, boxes[i], cells, x.cells, access)
				|| !z.add(i, boxes[i], cells, x.cells * y.cells, access)) {
				return null;
			}
		}
		BitSetDiscreteVoxelShape full = new BitSetDiscreteVoxelShape(x.cells, y.cells, z.cells);
		for (int i = 0; i < count; i++) {
			for (int cx = x.from[i]; cx < x.to[i]; cx++) {
				for (int cy = y.from[i]; cy < y.to[i]; cy++) {
					for (int cz = z.from[i]; cz < z.to[i]; cz++) {
						full.fill(cx, cy, cz);
					}
				}
			}
		}
		return x.merger instanceof DiscreteCubeMerger && y.merger instanceof DiscreteCubeMerger && z.merger instanceof DiscreteCubeMerger
			? access.cube(full)
			: access.array(full, x.coords, y.coords, z.coords);
	}

	/** Whether this is what the game makes for a box: one full block of cells and nothing else. */
	private static boolean isPlainBox(VoxelShape box, DiscreteVoxelShape cells) {
		if (cells.getClass() != BitSetDiscreteVoxelShape.class
			|| box.getClass() != CubeVoxelShape.class && box.getClass() != ArrayVoxelShape.class) {
			return false;
		}
		int xFrom = cells.firstFull(Direction.Axis.X);
		int yFrom = cells.firstFull(Direction.Axis.Y);
		int zFrom = cells.firstFull(Direction.Axis.Z);
		int xTo = cells.lastFull(Direction.Axis.X);
		int yTo = cells.lastFull(Direction.Axis.Y);
		int zTo = cells.lastFull(Direction.Axis.Z);
		if (xFrom < 0 || yFrom < 0 || zFrom < 0 || xFrom >= xTo || yFrom >= yTo || zFrom >= zTo
			|| xTo > cells.getXSize() || yTo > cells.getYSize() || zTo > cells.getZSize()) {
			return false;
		}
		for (int x = xFrom; x < xTo; x++) {
			for (int y = yFrom; y < yTo; y++) {
				for (int z = zFrom; z < zTo; z++) {
					if (!cells.isFull(x, y, z)) {
						return false;
					}
				}
			}
		}
		return true;
	}
}
