package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.List;
import java.util.function.Function;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.MixinNeighbours;
import shroototem.warpthread.layer4.ShapeAnswers;

/** The game works out the same shapes again for every wall. */
@Mixin(WallBlock.class)
public abstract class WallBlockMixin {
	/** Whether the shapes still depend on nothing but the measurements and the block state. */
	@Unique
	private static final boolean WARPTHREAD$UNCHANGED = MixinNeighbours.changing(WallBlock.class).isEmpty();

	@WrapOperation(
		method = "makeShapes",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/world/level/block/WallBlock;getShapeForEachState(Ljava/util/function/Function;[Lnet/minecraft/world/level/block/state/properties/Property;)Ljava/util/function/Function;"
		),
		require = 0
	)
	private Function<BlockState, VoxelShape> warpthread$shareShapes(
		WallBlock block,
		Function<BlockState, VoxelShape> shapes,
		Property<?>[] ignored,
		Operation<Function<BlockState, VoxelShape>> original,
		@Local(argsOnly = true, ordinal = 0) float postHeight,
		@Local(argsOnly = true, ordinal = 1) float wallTop
	) {
		if (!WARPTHREAD$UNCHANGED) {
			return original.call(block, shapes, ignored);
		}
		Function<BlockState, VoxelShape> shared = state -> ShapeAnswers.shape(
			List.of(
				WallBlock.class,
				postHeight,
				wallTop,
				state.getValue(WallBlock.UP),
				state.getValue(WallBlock.NORTH),
				state.getValue(WallBlock.EAST),
				state.getValue(WallBlock.SOUTH),
				state.getValue(WallBlock.WEST)
			),
			() -> shapes.apply(state)
		);
		return original.call(block, shared, ignored);
	}
}
