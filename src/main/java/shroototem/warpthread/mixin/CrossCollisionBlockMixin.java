package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.List;
import java.util.function.Function;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.MixinNeighbours;
import shroototem.warpthread.layer4.ShapeAnswers;

/** The game works out the same shapes again for every fence, pane and similar block. */
@Mixin(CrossCollisionBlock.class)
public abstract class CrossCollisionBlockMixin {
	/** Whether the shapes still depend on nothing but the measurements and the block state. */
	@Unique
	private static final boolean WARPTHREAD$UNCHANGED = MixinNeighbours.changing(CrossCollisionBlock.class).isEmpty();

	@WrapOperation(
		method = "makeShapes",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/world/level/block/CrossCollisionBlock;getShapeForEachState(Ljava/util/function/Function;[Lnet/minecraft/world/level/block/state/properties/Property;)Ljava/util/function/Function;"
		),
		require = 0
	)
	private Function<BlockState, VoxelShape> warpthread$shareShapes(
		CrossCollisionBlock block,
		Function<BlockState, VoxelShape> shapes,
		Property<?>[] ignored,
		Operation<Function<BlockState, VoxelShape>> original,
		@Local(argsOnly = true, ordinal = 0) float first,
		@Local(argsOnly = true, ordinal = 1) float second,
		@Local(argsOnly = true, ordinal = 2) float third,
		@Local(argsOnly = true, ordinal = 3) float fourth,
		@Local(argsOnly = true, ordinal = 4) float fifth
	) {
		if (!WARPTHREAD$UNCHANGED) {
			return original.call(block, shapes, ignored);
		}
		Function<BlockState, VoxelShape> shared = state -> ShapeAnswers.shape(
			List.of(
				CrossCollisionBlock.class,
				List.of(first, second, third, fourth, fifth),
				state.getValue(CrossCollisionBlock.NORTH),
				state.getValue(CrossCollisionBlock.EAST),
				state.getValue(CrossCollisionBlock.SOUTH),
				state.getValue(CrossCollisionBlock.WEST)
			),
			() -> shapes.apply(state)
		);
		return original.call(block, shared, ignored);
	}
}
