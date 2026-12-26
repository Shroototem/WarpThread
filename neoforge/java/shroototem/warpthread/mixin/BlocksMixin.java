package shroototem.warpthread.mixin;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer2.LazyBlockStateStats;

@Mixin(value = Blocks.class, priority = 500)
public abstract class BlocksMixin {
	@Redirect(
		method = "<clinit>",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/world/level/block/state/BlockState;initCache()V"
		),
		require = 0
	)
	private static void warpthread$deferVanillaBlockInitCache(BlockState state) {
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)) {
			LazyBlockStateStats.take();
			LazyBlockStateStats.recordDeferred(0, 1);
			return;
		}
		state.initCache();
	}
}
