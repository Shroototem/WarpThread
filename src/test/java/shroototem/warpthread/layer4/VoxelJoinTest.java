package shroototem.warpthread.layer4;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CubePointRange;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.IndexMerger;
import org.junit.jupiter.api.Test;

class VoxelJoinTest {
	private static final List<BooleanOp> OPS = List.of(BooleanOp.OR, BooleanOp.AND, BooleanOp.ONLY_FIRST, BooleanOp.ONLY_SECOND,
		BooleanOp.NOT_SAME, BooleanOp.FIRST, BooleanOp.SECOND, BooleanOp.NOT_AND, BooleanOp.FALSE);

	@Test
	void matchesTheGameForRandomShapes() throws Exception {
		Class<?> shapes = Class.forName("net.minecraft.world.phys.shapes.Shapes", false, getClass().getClassLoader());
		Method original = BitSetDiscreteVoxelShape.class.getDeclaredMethod("join", DiscreteVoxelShape.class, DiscreteVoxelShape.class,
			IndexMerger.class, IndexMerger.class, IndexMerger.class, BooleanOp.class);
		original.setAccessible(true);
		Method merger = shapes.getDeclaredMethod("createIndexMerger", int.class, DoubleList.class, DoubleList.class, boolean.class, boolean.class);
		merger.setAccessible(true);
		Random random = new Random(7);
		for (int round = 0; round < 20_000; round++) {
			DoubleList[] a = {coords(random), coords(random), coords(random)};
			DoubleList[] b = {coords(random), coords(random), coords(random)};
			if (random.nextInt(4) == 0) {
				b[random.nextInt(3)] = a[random.nextInt(3)];
			}
			BitSetDiscreteVoxelShape first = shape(random, a);
			BitSetDiscreteVoxelShape second = shape(random, b);
			BooleanOp op = OPS.get(random.nextInt(OPS.size()));
			boolean onlyFirst = op.apply(true, false);
			boolean onlySecond = op.apply(false, true);
			IndexMerger x = (IndexMerger) merger.invoke(null, 1, a[0], b[0], onlyFirst, onlySecond);
			IndexMerger y = (IndexMerger) merger.invoke(null, x.size() - 1, a[1], b[1], onlyFirst, onlySecond);
			IndexMerger z = (IndexMerger) merger.invoke(null, (x.size() - 1) * (y.size() - 1), a[2], b[2], onlyFirst, onlySecond);

			Object expected = original.invoke(null, first, second, x, y, z, op);
			BitSet storage = new BitSet();
			VoxelJoin.Bounds bounds = VoxelJoin.join(cells(first), cells(second), x, y, z, op, storage);

			assertEquals(field(expected, "storage"), storage, "cells in round " + round);
			assertEquals(
				List.of(field(expected, "xMin"), field(expected, "yMin"), field(expected, "zMin"),
					field(expected, "xMax"), field(expected, "yMax"), field(expected, "zMax")),
				List.of(bounds.xMin, bounds.yMin, bounds.zMin, bounds.xMax + 1, bounds.yMax + 1, bounds.zMax + 1), "bounds in round " + round);
		}
	}

	private static DoubleList coords(Random random) {
		if (random.nextBoolean()) {
			return cubePoints(1 << random.nextInt(4));
		}
		DoubleArrayList list = new DoubleArrayList();
		double at = random.nextInt(5) - 2;
		// A few are higher than the 64 cells that fit into one number.
		for (int i = 0, n = 2 + random.nextInt(random.nextInt(30) == 0 ? 90 : 6); i < n; i++) {
			list.add(at);
			at += random.nextInt(5) == 0 ? 0.5E-7 : (1 + random.nextInt(8)) / 16.0;
		}
		return list;
	}

	private static BitSetDiscreteVoxelShape shape(Random random, DoubleList[] coords) {
		BitSetDiscreteVoxelShape shape = new BitSetDiscreteVoxelShape(coords[0].size() - 1, coords[1].size() - 1, coords[2].size() - 1);
		int density = random.nextInt(5);
		for (int x = 0; x < shape.getXSize(); x++) {
			for (int y = 0; y < shape.getYSize(); y++) {
				for (int z = 0; z < shape.getZSize(); z++) {
					if (random.nextInt(4) < density) {
						shape.fill(x, y, z);
					}
				}
			}
		}
		return shape;
	}

	private static VoxelJoin.Cells cells(BitSetDiscreteVoxelShape shape) throws ReflectiveOperationException {
		return new VoxelJoin.Cells((BitSet) field(shape, "storage"), shape.getXSize(), shape.getYSize(), shape.getZSize());
	}

	private static Object field(Object owner, String name) throws ReflectiveOperationException {
		Field field = BitSetDiscreteVoxelShape.class.getDeclaredField(name);
		field.setAccessible(true);
		return field.get(owner);
	}

	/** Not public in every version. */
	private static DoubleList cubePoints(int parts) {
		try {
			var constructor = CubePointRange.class.getDeclaredConstructor(int.class);
			constructor.setAccessible(true);
			return constructor.newInstance(parts);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}
}
