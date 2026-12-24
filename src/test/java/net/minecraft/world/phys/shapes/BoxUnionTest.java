package net.minecraft.world.phys.shapes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;
import shroototem.warpthread.layer4.BoxUnion;

/** Lives in the game's package so that it can compare with parts of the shape classes that are not public. */
class BoxUnionTest {
	static final BoxUnion.Access ACCESS = new BoxUnion.Access() {
		@Override
		public IndexMerger merger(int cost, DoubleList first, DoubleList second) {
			return Shapes.createIndexMerger(cost, first, second, true, true);
		}

		@Override
		public DiscreteVoxelShape cells(VoxelShape shape) {
			return shape.shape;
		}

		@Override
		public DoubleList coords(VoxelShape shape, Direction.Axis axis) {
			return shape.getCoords(axis);
		}

		@Override
		public VoxelShape cube(DiscreteVoxelShape cells) {
			return new CubeVoxelShape(cells);
		}

		@Override
		public VoxelShape array(DiscreteVoxelShape cells, DoubleList xs, DoubleList ys, DoubleList zs) {
			return new ArrayVoxelShape(cells, xs, ys, zs);
		}
	};

	@Test
	void addsRandomBoxesLikeTheGame() {
		Random random = new Random(11);
		int done = 0;
		for (int round = 0; round < 40_000; round++) {
			int grid = List.of(2, 4, 8, 16, 32, 10, 7).get(random.nextInt(7));
			double noise = random.nextInt(4) == 0 ? 2.0E-7 : 0.0;
			List<VoxelShape> boxes = new ArrayList<>();
			int count = 2 + random.nextInt(8);
			while (boxes.size() < count) {
				double[] c = new double[6];
				for (int axis = 0; axis < 3; axis++) {
					int from = random.nextInt(grid + 2) - 1;
					int to = from + 1 + random.nextInt(grid);
					c[axis] = (double) from / grid + noise * random.nextDouble();
					c[axis + 3] = (double) to / grid + noise * random.nextDouble();
				}
				VoxelShape box = Shapes.box(c[0], c[1], c[2], c[3], c[4], c[5]);
				if (!box.isEmpty()) {
					boxes.add(box);
				}
			}
			done += check(boxes, "round " + round);
		}
		assertTrue(done > 39_000, "only " + done + " were done without the game's code");
	}

	@Test
	void optimizesJoinedShapesLikeTheGame() {
		Random random = new Random(12);
		for (int round = 0; round < 5_000; round++) {
			VoxelShape shape = Shapes.empty();
			for (int i = 0; i < 6; i++) {
				int x = random.nextInt(15);
				int y = random.nextInt(15);
				int z = random.nextInt(15);
				VoxelShape box = Shapes.box(x / 16.0, y / 16.0, z / 16.0,
					(x + 1 + random.nextInt(16 - x)) / 16.0, (y + 1 + random.nextInt(16 - y)) / 16.0, (z + 1 + random.nextInt(16 - z)) / 16.0);
				shape = Shapes.joinUnoptimized(shape, random.nextBoolean() ? box.move(0.0, 0.25, 0.0) : box,
					random.nextInt(4) == 0 ? BooleanOp.ONLY_FIRST : BooleanOp.OR);
				List<VoxelShape> boxes = new ArrayList<>();
				shape.forAllBoxes((x1, y1, z1, x2, y2, z2) -> boxes.add(Shapes.box(x1, y1, z1, x2, y2, z2)));
				check(boxes, "round " + round);
			}
		}
	}

	private static int check(List<VoxelShape> boxes, String message) {
		VoxelShape actual = BoxUnion.add(boxes.toArray(VoxelShape[]::new), boxes.size(), ACCESS);
		if (actual == null) {
			return 0;
		}
		VoxelShape expected = Shapes.empty();
		for (VoxelShape box : boxes) {
			expected = Shapes.joinUnoptimized(expected, box, BooleanOp.OR);
		}
		assertEquals(expected.getClass(), actual.getClass(), message);
		for (Direction.Axis axis : Direction.Axis.values()) {
			assertEquals(expected.getCoords(axis).getClass(), actual.getCoords(axis).getClass(), message);
			assertEquals(expected.getCoords(axis), actual.getCoords(axis), message);
			assertEquals(expected.shape.getSize(axis), actual.shape.getSize(axis), message);
			assertEquals(expected.shape.firstFull(axis), actual.shape.firstFull(axis), message);
			assertEquals(expected.shape.lastFull(axis), actual.shape.lastFull(axis), message);
		}
		for (int x = 0; x < expected.shape.getXSize(); x++) {
			for (int y = 0; y < expected.shape.getYSize(); y++) {
				for (int z = 0; z < expected.shape.getZSize(); z++) {
					assertEquals(expected.shape.isFull(x, y, z), actual.shape.isFull(x, y, z), message);
				}
			}
		}
		return 1;
	}
}
