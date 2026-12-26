package shroototem.warpthread.mixin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer4.ShapeJoinCache;
import shroototem.warpthread.layer4.ShapeUnions;

@Mixin(value = VoxelShape.class, priority = 500)
public abstract class VoxelShapeMixin {
	@Shadow
	public abstract void forAllBoxes(Shapes.DoubleLineConsumer consumer);

	/** The game rebuilds the whole shape for every box in it. */
	@Inject(method = "optimize", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$addBoxesAtOnce(CallbackInfoReturnable<VoxelShape> cir) {
		VoxelShape self = (VoxelShape) (Object) this;
		ShapeJoinCache.ShapeKey key = ShapeJoinCache.shapeKey(self);
		if (key != null) {
			VoxelShape cached = ShapeJoinCache.getOptimized(key);
			if (cached != null) {
				cir.setReturnValue(cached);
				return;
			}
		}
		List<VoxelShape> boxes = new ArrayList<>();
		this.forAllBoxes((x1, y1, z1, x2, y2, z2) -> {
			VoxelShape box = Shapes.box(x1, y1, z1, x2, y2, z2);
			// Adding an empty shape changes nothing.
			if (!box.isEmpty()) {
				boxes.add(box);
			}
		});
		VoxelShape result = ShapeUnions.add(boxes);
		if (key != null) {
			ShapeJoinCache.putOptimized(key, result);
		}
		cir.setReturnValue(result);
	}
}
