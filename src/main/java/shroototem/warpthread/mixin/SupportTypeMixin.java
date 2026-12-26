package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.ShapeAnswers;

/** The game asks this for every side of every block state, although most of them share their shapes. */
@Mixin(targets = {
	"net.minecraft.world.level.block.SupportType$2",
	"net.minecraft.world.level.block.SupportType$3"
})
public abstract class SupportTypeMixin {
	@WrapOperation(
		method = "isSupporting",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"
		),
		require = 0
	)
	private boolean warpthread$rememberSupport(VoxelShape face, VoxelShape support, BooleanOp op, Operation<Boolean> original) {
		return ShapeAnswers.ask(support, face, () -> original.call(face, support, op));
	}
}
