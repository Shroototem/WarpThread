package shroototem.warpthread.layer4;

import java.util.BitSet;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.IndexMerger;

/**
 * Merges two block shapes cell by cell, with the same result as the game's own code. The game runs three
 * nested callbacks for each cell, and mods merge thousands of shapes while their blocks are created. This takes up to
 * 64 cells at a time.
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
		long neither = op.apply(false, false) ? -1L : 0L;
		long onlyFirst = op.apply(true, false) ? -1L : 0L;
		long onlySecond = op.apply(false, true) ? -1L : 0L;
		long both = op.apply(true, true) ? -1L : 0L;
		int height = z.length / 2;
		int words = (height + 63) >>> 6;
		long lastWord = (height & 63) == 0 ? -1L : (1L << height) - 1L;
		Columns firstColumns = new Columns(first, z, 0, words);
		Columns secondColumns = new Columns(second, z, 1, words);
		long[] cells = new long[(int) (((long) (x.length / 2) * (y.length / 2) * height + 63) >>> 6)];
		long[] used = new long[words];
		Bounds bounds = new Bounds();
		int start = 0;
		for (int xr = 0; xr < x.length; xr += 2) {
			boolean sliceUsed = false;
			for (int yr = 0; yr < y.length; yr += 2, start += height) {
				int a = firstColumns.find(x[xr], y[yr]);
				int b = secondColumns.find(x[xr + 1], y[yr + 1]);
				long any = 0L;
				for (int word = 0; word < words; word++) {
					long inFirst = firstColumns.bits[a + word];
					long inSecond = secondColumns.bits[b + word];
					long full = inFirst & inSecond & both | inFirst & ~inSecond & onlyFirst
						| ~inFirst & inSecond & onlySecond | ~inFirst & ~inSecond & neither;
					if (word == words - 1) {
						full &= lastWord;
					}
					if (full != 0L) {
						any |= full;
						used[word] |= full;
						int at = start + word * 64;
						cells[at >>> 6] |= full << at;
						if ((at & 63) != 0 && full >>> 64 - (at & 63) != 0L) {
							cells[(at >>> 6) + 1] |= full >>> 64 - (at & 63);
						}
					}
				}
				if (any != 0L) {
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
		for (int word = 0; word < words; word++) {
			if (used[word] != 0L) {
				bounds.zMin = Math.min(bounds.zMin, word * 64 + Long.numberOfTrailingZeros(used[word]));
				bounds.zMax = word * 64 + 63 - Long.numberOfLeadingZeros(used[word]);
			}
		}
		result.or(BitSet.valueOf(cells));
		return bounds;
	}

	/** The columns of one shape, stretched to the height of the result. Most of them are needed many times. */
	private static final class Columns {
		private final Cells cells;
		private final int[] z;
		private final int side;
		private final int words;
		private final boolean monotonic;
		private final int[] zStart;
		private final int[] zEnd;
		/** The first column is empty and stands for everything outside of the shape. */
		private final long[] bits;
		private final boolean[] ready;

		private Columns(Cells cells, int[] z, int side, int words) {
			this.cells = cells;
			this.z = z;
			this.side = side;
			this.words = words;
			this.bits = new long[(cells.xSize * cells.ySize + 1) * words];
			this.ready = new boolean[cells.xSize * cells.ySize];
			int[] starts = new int[cells.zSize];
			int[] ends = new int[cells.zSize];
			java.util.Arrays.fill(starts, -1);
			boolean mono = true;
			for (int zr = side, r = 0; zr < z.length; zr += 2, r++) {
				int cell = z[zr];
				if (cell >= 0 && cell < cells.zSize) {
					if (starts[cell] < 0) {
						starts[cell] = r;
						ends[cell] = r + 1;
					} else if (ends[cell] == r) {
						ends[cell] = r + 1;
					} else {
						mono = false;
						break;
					}
				}
			}
			this.monotonic = mono;
			this.zStart = starts;
			this.zEnd = ends;
		}

		private int find(int x, int y) {
			if (x < 0 || y < 0 || x >= this.cells.xSize || y >= this.cells.ySize) {
				return 0;
			}
			int column = x * this.cells.ySize + y;
			int at = (column + 1) * this.words;
			if (!this.ready[column]) {
				this.ready[column] = true;
				int start = column * this.cells.zSize;
				int end = start + this.cells.zSize;
				int next = this.cells.full.nextSetBit(start);
				if (next >= 0 && next < end) {
					if (this.monotonic) {
						while (next >= 0 && next < end) {
							int clear = this.cells.full.nextClearBit(next);
							if (clear > end) {
								clear = end;
							}
							int runLo = -1;
							int runHi = -1;
							for (int cell = next - start, limit = clear - start; cell < limit; cell++) {
								int lo = this.zStart[cell];
								if (lo < 0) {
									continue;
								}
								int hi = this.zEnd[cell];
								if (runLo < 0) {
									runLo = lo;
									runHi = hi;
								} else if (lo == runHi) {
									runHi = hi;
								} else {
									setBitRange(at, runLo, runHi);
									runLo = lo;
									runHi = hi;
								}
							}
							if (runLo >= 0) {
								setBitRange(at, runLo, runHi);
							}
							if (clear >= end) {
								break;
							}
							next = this.cells.full.nextSetBit(clear);
						}
					} else {
						for (int zr = this.side; zr < this.z.length; zr += 2) {
							int cell = this.z[zr];
							if (cell >= 0 && cell < this.cells.zSize && this.cells.full.get(start + cell)) {
								this.bits[at + (zr >> 7)] |= 1L << (zr >> 1);
							}
						}
					}
				}
			}
			return at;
		}

		private void setBitRange(int at, int lo, int hi) {
			int firstWord = lo >>> 6;
			int lastWord = (hi - 1) >>> 6;
			if (firstWord == lastWord) {
				this.bits[at + firstWord] |= (~0L << lo) & (~0L >>> -hi);
			} else {
				this.bits[at + firstWord] |= ~0L << lo;
				for (int w = firstWord + 1; w < lastWord; w++) {
					this.bits[at + w] = ~0L;
				}
				this.bits[at + lastWord] |= ~0L >>> -hi;
			}
		}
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
}
