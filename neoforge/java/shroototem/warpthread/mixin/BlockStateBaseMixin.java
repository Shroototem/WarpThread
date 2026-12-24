package shroototem.warpthread.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer2.LazyBlockStateStats;

@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateBaseMixin {
	@Shadow
	public abstract void initCache();

	// One lock for all states, because the code that fills this cache need not be safe to run on several threads at once.
	@Unique
	private static final Object WARPTHREAD$INIT_CACHE_LOCK = new Object();

	// 0 = uninitialized, 1 = initializing on warpthread$initThread, 2 = initialized
	@Unique
	private volatile int warpthread$cacheState;

	@Unique
	private Thread warpthread$initThread;

	@Unique
	private void warpthread$ensureCacheInitialized() {
		if (this.warpthread$cacheState == 2 || !LazyBlockStateStats.isOurs()) {
			return;
		}
		Thread current = Thread.currentThread();
		if (this.warpthread$cacheState == 1 && this.warpthread$initThread == current) {
			return;
		}
		synchronized (WARPTHREAD$INIT_CACHE_LOCK) {
			if (this.warpthread$cacheState == 2
				|| (this.warpthread$cacheState == 1 && this.warpthread$initThread == current)) {
				return;
			}
			this.warpthread$initThread = current;
			this.warpthread$cacheState = 1;
			try {
				this.initCache();
				this.warpthread$cacheState = 2;
				LazyBlockStateStats.recordInitialized();
			} catch (Throwable t) {
				this.warpthread$cacheState = 0;
				throw t;
			} finally {
				this.warpthread$initThread = null;
			}
		}
	}

	@Inject(method = "initCache()V", at = @At("RETURN"))
	private void warpthread$markCacheReady(CallbackInfo ci) {
		this.warpthread$cacheState = 2;
	}

	@Inject(
		method = {
			"isSolid()Z",
			//? if >=1.21.2 {
			"propagatesSkylightDown()Z",
			"getLightDampening()I",
			"getOcclusionShape()Lnet/minecraft/world/phys/shapes/VoxelShape;",
			"isSolidRender()Z",
			//?}
			"hasLargeCollisionShape()Z",
			"getFluidState()Lnet/minecraft/world/level/material/FluidState;",
			"isRandomlyTicking()Z"
		},
		at = @At("HEAD")
	)
	private void warpthread$guardZeroArgGetters(CallbackInfoReturnable<?> cir) {
		warpthread$ensureCacheInitialized();
	}

	//? if >=1.21.2 {
	@Inject(
		method = "getFaceOcclusionShape(Lnet/minecraft/core/Direction;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
		at = @At("HEAD")
	)
	private void warpthread$guardFaceOcclusionShape(Direction direction, CallbackInfoReturnable<?> cir) {
		warpthread$ensureCacheInitialized();
	}
	//?} else {
	/*@Inject(
		method = "getFaceOcclusionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
		at = @At("HEAD")
	)
	private void warpthread$guardFaceOcclusionShape(BlockGetter level, BlockPos pos, Direction direction, CallbackInfoReturnable<?> cir) {
		warpthread$ensureCacheInitialized();
	}
	*///?}

	@Inject(
		method = {
			//? if <1.21.2 {
			/*"propagatesSkylightDown(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z",
			"getLightBlock(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)I",
			"getOcclusionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
			"isSolidRender(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z",
			*///?}
			"getCollisionShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
			"isCollisionShapeFullBlock(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z"
		},
		at = @At("HEAD")
	)
	private void warpthread$guardLevelPosGetters(BlockGetter level, BlockPos pos, CallbackInfoReturnable<?> cir) {
		warpthread$ensureCacheInitialized();
	}

	@Inject(
		method = "isFaceSturdy(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Lnet/minecraft/world/level/block/SupportType;)Z",
		at = @At("HEAD")
	)
	private void warpthread$guardIsFaceSturdy(
		BlockGetter level,
		BlockPos pos,
		Direction direction,
		SupportType supportType,
		CallbackInfoReturnable<Boolean> cir
	) {
		warpthread$ensureCacheInitialized();
	}
}
