package shroototem.warpthread.mixin;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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
}
