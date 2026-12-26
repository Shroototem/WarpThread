package shroototem.warpthread.mixin;

import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer4.ShapeJoinCache;

@Mixin(value = Shapes.class, priority = 500)
public abstract class ShapesMixin {
	@Unique
	private static final ThreadLocal<ShapeJoinCache.JoinKey> warpthread$pendingJoin = new ThreadLocal<>();

	@Inject(method = "joinUnoptimized", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$reuseJoinedShape(
		VoxelShape first,
		VoxelShape second,
		BooleanOp op,
		CallbackInfoReturnable<VoxelShape> cir
	) {
		if (!ShapeJoinCache.isActive()
			|| first == second
			|| first == null
			|| second == null
			|| op == null
			|| op.apply(false, false)
			|| first.isEmpty()
			|| second.isEmpty()) {
			return;
		}
		if (warpthread$pendingJoin.get() != null) {
			return;
		}
		ShapeJoinCache.JoinKey key = ShapeJoinCache.joinKey(first, second, op);
		if (key == null) {
			return;
		}
		VoxelShape cached = ShapeJoinCache.getJoin(key);
		if (cached != null) {
			cir.setReturnValue(cached);
			return;
		}
		warpthread$pendingJoin.set(key);
	}

	@Inject(method = "joinUnoptimized", at = @At("RETURN"), require = 0)
	private static void warpthread$rememberJoinedShape(
		VoxelShape first,
		VoxelShape second,
		BooleanOp op,
		CallbackInfoReturnable<VoxelShape> cir
	) {
		ShapeJoinCache.JoinKey key = warpthread$pendingJoin.get();
		if (key != null) {
			warpthread$pendingJoin.remove();
			ShapeJoinCache.putJoin(key, cir.getReturnValue());
		}
	}
}
