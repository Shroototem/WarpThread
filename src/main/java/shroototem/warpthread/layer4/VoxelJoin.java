package shroototem.warpthread.layer4;

import java.util.BitSet;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.IndexMerger;

/**
 * Merges two block shapes cell by cell, with the same result as the game's own code. The game runs three
 * nested callbacks for each cell, and mods merge thousands of shapes while their blocks are created.
 */
public final class VoxelJoin {
	/** One of the two shapes: which cells are full, in x, y, z order. */
	public record Cells(BitSet full, int xSize, int ySize, int zSize) {
	}

	/** Receives the result: its bounds, as inclusive minimum and maximum, untouched if nothing is full. */
	public static final class Bounds {
		public int xMin = Integer.MAX_VALUE;
		public int yMin = Integer.MAX_VALUE;
		public int zMin = Integer.MAX_VALUE;
		public int xMax = Integer.MIN_VALUE;
		public int yMax = Integer.MIN_VALUE;
		public int zMax = Integer.MIN_VALUE;
	}

	private VoxelJoin() {
	}

	public static Bounds join(Cells first, Cells second, IndexMerger xs, IndexMerger ys, IndexMerger zs, BooleanOp op, BitSet result) {
		int[] x = indexes(xs);
		int[] y = indexes(ys);
		int[] z = indexes(zs);
		boolean neither = op.apply(false, false);
		boolean onlyFirst = op.apply(true, false);
		boolean onlySecond = op.apply(false, true);
		boolean both = op.apply(true, true);
		Bounds bounds = new Bounds();
		int cell = 0;
		for (int xr = 0; xr < x.length; xr += 2) {
			boolean sliceUsed = false;
			for (int yr = 0; yr < y.length; yr += 2) {
				int firstColumn = column(first, x[xr], y[yr]);
				int secondColumn = column(second, x[xr + 1], y[yr + 1]);
				boolean columnUsed = false;
				for (int zr = 0; zr < z.length; zr += 2, cell++) {
					boolean inFirst = isFull(first, firstColumn, z[zr]);
					boolean inSecond = isFull(second, secondColumn, z[zr + 1]);
					if (inFirst ? inSecond ? both : onlyFirst : inSecond ? onlySecond : neither) {
						result.set(cell);
						bounds.zMin = Math.min(bounds.zMin, zr >> 1);
						bounds.zMax = Math.max(bounds.zMax, zr >> 1);
						columnUsed = true;
					}
				}
				if (columnUsed) {
					bounds.yMin = Math.min(bounds.yMin, yr >> 1);
					bounds.yMax = Math.max(bounds.yMax, yr >> 1);
					sliceUsed = true;
				}
			}
			if (sliceUsed) {
				bounds.xMin = Math.min(bounds.xMin, xr >> 1);
				bounds.xMax = Math.max(bounds.xMax, xr >> 1);
			}
		}
		return bounds;
	}

	/** Pairs of indexes into the first and the second shape, one pair per result index. */
	private static int[] indexes(IndexMerger merger) {
		int[] pairs = new int[Math.max(0, merger.size() - 1) * 2];
		merger.forMergedIndexes((first, second, result) -> {
			pairs[result * 2] = first;
			pairs[result * 2 + 1] = second;
			return true;
		});
		return pairs;
	}

	private static int column(Cells cells, int x, int y) {
		return x < 0 || y < 0 || x >= cells.xSize || y >= cells.ySize ? -1 : (x * cells.ySize + y) * cells.zSize;
	}

	private static boolean isFull(Cells cells, int column, int z) {
		return column >= 0 && z >= 0 && z < cells.zSize && cells.full.get(column + z);
	}
}
