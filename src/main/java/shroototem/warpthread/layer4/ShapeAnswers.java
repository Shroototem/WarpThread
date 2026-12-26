package shroototem.warpthread.layer4;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Remembers what the game has already worked out about block shapes while it starts. Thousands of block states share
 * one shape, and the game asks the same about it for each of them. Shapes never change, so neither do the answers.
 */
public final class ShapeAnswers {
	private static final String GAME_SHAPES = VoxelShape.class.getPackageName();

	/** Null as soon as the game has started. */
	private static volatile ShapeAnswers current = new ShapeAnswers();

	private final Map<Object, Map<VoxelShape, Boolean>> answers = new IdentityHashMap<>();
	private final Map<List<?>, VoxelShape> shapes = new HashMap<>();

	private ShapeAnswers() {
	}

	/** The answer to a yes or no question about a shape. The question is known by its object. */
	public static boolean ask(Object question, VoxelShape shape, BooleanSupplier original) {
		ShapeAnswers known = current;
		// Shapes from elsewhere could behave in their own way.
		if (known == null || shape == null || !GAME_SHAPES.equals(shape.getClass().getPackageName())) {
			return original.getAsBoolean();
		}
		synchronized (known.answers) {
			Map<VoxelShape, Boolean> before = known.answers.get(question);
			Boolean answer = before == null ? null : before.get(shape);
			if (answer != null) {
				return answer;
			}
		}
		boolean answer = original.getAsBoolean();
		synchronized (known.answers) {
			known.answers.computeIfAbsent(question, key -> new IdentityHashMap<>()).put(shape, answer);
		}
		return answer;
	}

	/** The shape that belongs to these measurements and block state values. */
	public static VoxelShape shape(List<?> key, Supplier<VoxelShape> original) {
		ShapeAnswers known = current;
		if (known == null) {
			return original.get();
		}
		synchronized (known.shapes) {
			VoxelShape shape = known.shapes.get(key);
			if (shape != null) {
				return shape;
			}
		}
		VoxelShape shape = original.get();
		if (shape != null) {
			synchronized (known.shapes) {
				known.shapes.put(key, shape);
			}
		}
		return shape;
	}

	/** Gives the memory back. From here on the game works everything out by itself again. */
	public static void close() {
		current = null;
		ShapeJoinCache.close();
	}
}
