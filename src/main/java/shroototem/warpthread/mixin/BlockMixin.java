package shroototem.warpthread.mixin;

import com.google.common.cache.LoadingCache;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.ShapeAnswers;

@Mixin(Block.class)
public abstract class BlockMixin {
	@Inject(method = "isShapeFullBlock", at = @At("HEAD"), cancellable = true)
	private static void warpthread$fastIsShapeFullBlock(VoxelShape shape, CallbackInfoReturnable<Boolean> cir) {
		if (shape == Shapes.block()) {
			cir.setReturnValue(true);
		} else if (shape == Shapes.empty() || shape.isEmpty()) {
			cir.setReturnValue(false);
		}
	}

	/** The game only remembers 512 shapes, far fewer than it asks about while it starts. */
	@WrapOperation(
		method = "isShapeFullBlock",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lcom/google/common/cache/LoadingCache;getUnchecked(Ljava/lang/Object;)Ljava/lang/Object;",
			remap = false
		),
		require = 0
	)
	private static Object warpthread$rememberFullBlock(LoadingCache<?, ?> cache, Object shape, Operation<Object> original) {
		return shape instanceof VoxelShape known
			? (Object) ShapeAnswers.ask(cache, known, () -> (Boolean) original.call(cache, shape))
			: original.call(cache, shape);
	}
}
