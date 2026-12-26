package shroototem.warpthread.layer4;

import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.shapes.ArrayVoxelShape;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CubeVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import shroototem.warpthread.mixin.ArrayVoxelShapeInvoker;
import shroototem.warpthread.mixin.BitSetDiscreteVoxelShapeAccessor;
import shroototem.warpthread.mixin.CubeVoxelShapeInvoker;
import shroototem.warpthread.mixin.VoxelShapeAccessor;

/**
 * Remembers the results of {@link Shapes#joinUnoptimized} and {@link VoxelShape#optimize} by the content of the
 * shapes while the game starts, and hands out a fresh copy each time. {@link Shapes#block()} and
 * {@link Shapes#empty()} stay the same singleton objects. Switched off if another mod changes those classes,
 * and cleared as soon as the main menu is reached.
 */
public final class ShapeJoinCache {
	private static final int MAX_ENTRIES = 16_384;

	private static volatile ShapeJoinCache current = new ShapeJoinCache();
	private static volatile Boolean allowed;

	private final ConcurrentHashMap<JoinKey, VoxelShape> joins = new ConcurrentHashMap<>(1024);
	private final ConcurrentHashMap<ShapeKey, VoxelShape> optimized = new ConcurrentHashMap<>(1024);

	private ShapeJoinCache() {
	}

	public static boolean isActive() {
		if (current == null) {
			return false;
		}
		Boolean ok = allowed;
		if (ok == null) {
			ok = MixinNeighbours.changing(Shapes.class, VoxelShape.class).isEmpty();
			allowed = ok;
		}
		return ok;
	}

	public static JoinKey joinKey(VoxelShape first, VoxelShape second, BooleanOp op) {
		if (!isActive() || first == null || second == null || op == null) {
			return null;
		}
		ShapeKey a = ShapeKey.of(first);
		if (a == null) {
			return null;
		}
		ShapeKey b = ShapeKey.of(second);
		if (b == null) {
			return null;
		}
		int mask = (op.apply(false, false) ? 1 : 0)
			| (op.apply(true, false) ? 2 : 0)
			| (op.apply(false, true) ? 4 : 0)
			| (op.apply(true, true) ? 8 : 0);
		return new JoinKey(a, b, mask);
	}

	public static VoxelShape getJoin(JoinKey key) {
		ShapeJoinCache cache = current;
		if (cache == null || key == null) {
			return null;
		}
		VoxelShape template = cache.joins.get(key);
		return template == null ? null : freshCopy(template);
	}

	public static void putJoin(JoinKey key, VoxelShape result) {
		ShapeJoinCache cache = current;
		if (cache == null || key == null || result == null || cache.joins.size() >= MAX_ENTRIES) {
			return;
		}
		VoxelShape stored = copyForCache(result);
		if (stored != null) {
			cache.joins.putIfAbsent(key, stored);
		}
	}

	public static ShapeKey shapeKey(VoxelShape shape) {
		if (!isActive() || shape == null) {
			return null;
		}
		return ShapeKey.of(shape);
	}

	public static VoxelShape getOptimized(ShapeKey key) {
		ShapeJoinCache cache = current;
		if (cache == null || key == null) {
			return null;
		}
		VoxelShape template = cache.optimized.get(key);
		return template == null ? null : freshCopy(template);
	}

	public static void putOptimized(ShapeKey key, VoxelShape result) {
		ShapeJoinCache cache = current;
		if (cache == null || key == null || result == null || cache.optimized.size() >= MAX_ENTRIES) {
			return;
		}
		VoxelShape stored = copyForCache(result);
		if (stored != null) {
			cache.optimized.putIfAbsent(key, stored);
		}
	}

	public static void close() {
		current = null;
	}

	private static VoxelShape copyForCache(VoxelShape shape) {
		if (shape == Shapes.empty() || shape == Shapes.block()) {
			return shape;
		}
		Class<?> type = shape.getClass();
		if (type != CubeVoxelShape.class && type != ArrayVoxelShape.class) {
			return null;
		}
		DiscreteVoxelShape discrete = ((VoxelShapeAccessor) shape).warpthread$shape();
		if (discrete == null || discrete.getClass() != BitSetDiscreteVoxelShape.class) {
			return null;
		}
		return freshCopy(shape);
	}

	static VoxelShape freshCopy(VoxelShape template) {
		if (template == Shapes.empty()) {
			return Shapes.empty();
		}
		if (template == Shapes.block()) {
			return Shapes.block();
		}
		VoxelShapeAccessor accessor = (VoxelShapeAccessor) template;
		BitSetDiscreteVoxelShape discreteCopy = copyDiscrete((BitSetDiscreteVoxelShape) accessor.warpthread$shape());
		if (template.getClass() == CubeVoxelShape.class) {
			return CubeVoxelShapeInvoker.warpthread$create(discreteCopy);
		}
		return ArrayVoxelShapeInvoker.warpthread$create(
			discreteCopy,
			copyDoubleList(accessor.warpthread$coords(Direction.Axis.X)),
			copyDoubleList(accessor.warpthread$coords(Direction.Axis.Y)),
			copyDoubleList(accessor.warpthread$coords(Direction.Axis.Z))
		);
	}

	private static BitSetDiscreteVoxelShape copyDiscrete(BitSetDiscreteVoxelShape src) {
		BitSetDiscreteVoxelShape copy = new BitSetDiscreteVoxelShape(src.getXSize(), src.getYSize(), src.getZSize());
		BitSetDiscreteVoxelShapeAccessor srcAcc = (BitSetDiscreteVoxelShapeAccessor) (Object) src;
		BitSetDiscreteVoxelShapeAccessor dstAcc = (BitSetDiscreteVoxelShapeAccessor) (Object) copy;
		BitSet srcBits = srcAcc.warpthread$getStorage();
		if (!srcBits.isEmpty()) {
			dstAcc.warpthread$getStorage().or(srcBits);
		}
		dstAcc.warpthread$setXMin(srcAcc.warpthread$getXMin());
		dstAcc.warpthread$setYMin(srcAcc.warpthread$getYMin());
		dstAcc.warpthread$setZMin(srcAcc.warpthread$getZMin());
		dstAcc.warpthread$setXMax(srcAcc.warpthread$getXMax());
		dstAcc.warpthread$setYMax(srcAcc.warpthread$getYMax());
		dstAcc.warpthread$setZMax(srcAcc.warpthread$getZMax());
		return copy;
	}

	private static DoubleList copyDoubleList(DoubleList list) {
		int size = list.size();
		double[] arr = new double[size];
		for (int i = 0; i < size; i++) {
			arr[i] = list.getDouble(i);
		}
		return DoubleArrayList.wrap(arr);
	}

	public static final class ShapeKey {
		private final boolean cube;
		private final int xSize;
		private final int ySize;
		private final int zSize;
		private final long[] words;
		private final double[] xs;
		private final double[] ys;
		private final double[] zs;
		private final int hash;

		ShapeKey(boolean cube, int xSize, int ySize, int zSize, long[] words, double[] xs, double[] ys, double[] zs) {
			this.cube = cube;
			this.xSize = xSize;
			this.ySize = ySize;
			this.zSize = zSize;
			this.words = words;
			this.xs = xs;
			this.ys = ys;
			this.zs = zs;
			int h = cube ? 1 : 0;
			h = 31 * h + xSize;
			h = 31 * h + ySize;
			h = 31 * h + zSize;
			h = 31 * h + Arrays.hashCode(words);
			if (!cube) {
				h = 31 * h + Arrays.hashCode(xs);
				h = 31 * h + Arrays.hashCode(ys);
				h = 31 * h + Arrays.hashCode(zs);
			}
			this.hash = h;
		}

		static ShapeKey of(VoxelShape shape) {
			Class<?> type = shape.getClass();
			boolean cube;
			if (type == CubeVoxelShape.class) {
				cube = true;
			} else if (type == ArrayVoxelShape.class) {
				cube = false;
			} else {
				return null;
			}
			VoxelShapeAccessor accessor = (VoxelShapeAccessor) shape;
			DiscreteVoxelShape discrete = accessor.warpthread$shape();
			if (discrete == null || discrete.getClass() != BitSetDiscreteVoxelShape.class) {
				return null;
			}
			long[] words = ((BitSetDiscreteVoxelShapeAccessor) (Object) discrete).warpthread$getStorage().toLongArray();
			if (cube) {
				return new ShapeKey(true, discrete.getXSize(), discrete.getYSize(), discrete.getZSize(), words, null, null, null);
			}
			return new ShapeKey(
				false,
				discrete.getXSize(),
				discrete.getYSize(),
				discrete.getZSize(),
				words,
				toArray(accessor.warpthread$coords(Direction.Axis.X)),
				toArray(accessor.warpthread$coords(Direction.Axis.Y)),
				toArray(accessor.warpthread$coords(Direction.Axis.Z))
			);
		}

		private static double[] toArray(DoubleList list) {
			int size = list.size();
			double[] arr = new double[size];
			for (int i = 0; i < size; i++) {
				arr[i] = list.getDouble(i);
			}
			return arr;
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof ShapeKey other)) {
				return false;
			}
			return this.hash == other.hash
				&& this.cube == other.cube
				&& this.xSize == other.xSize
				&& this.ySize == other.ySize
				&& this.zSize == other.zSize
				&& Arrays.equals(this.words, other.words)
				&& (this.cube || (Arrays.equals(this.xs, other.xs) && Arrays.equals(this.ys, other.ys) && Arrays.equals(this.zs, other.zs)));
		}
	}

	public static final class JoinKey {
		private final ShapeKey first;
		private final ShapeKey second;
		private final int opMask;
		private final int hash;

		JoinKey(ShapeKey first, ShapeKey second, int opMask) {
			this.first = first;
			this.second = second;
			this.opMask = opMask;
			int h = first.hashCode();
			h = 31 * h + second.hashCode();
			h = 31 * h + opMask;
			this.hash = h;
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public boolean equals(Object obj) {
			if (this == obj) {
				return true;
			}
			if (!(obj instanceof JoinKey other)) {
				return false;
			}
			return this.hash == other.hash
				&& this.opMask == other.opMask
				&& this.first.equals(other.first)
				&& this.second.equals(other.second);
		}
	}
}
