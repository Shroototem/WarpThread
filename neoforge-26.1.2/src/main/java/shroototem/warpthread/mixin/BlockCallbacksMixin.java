package shroototem.warpthread.mixin;

import java.util.Locale;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.LazyBlockStateStats;

@Mixin(targets = "net.neoforged.neoforge.registries.NeoForgeRegistryCallbacks$BlockCallbacks")
public abstract class BlockCallbacksMixin {
	@Shadow
	@Final
	private Set<Block> addedBlocks;

	@Unique
	private long warpthread$bakeStartNanos;

	@Inject(method = "onBake", at = @At("HEAD"))
	private void warpthread$deferBlockStateCaches(Registry<Block> registry, CallbackInfo ci) {
		this.warpthread$bakeStartNanos = System.nanoTime();
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)
			|| this.addedBlocks == null
			|| this.addedBlocks.isEmpty()) {
			return;
		}
		int blocks = this.addedBlocks.size();
		int states = 0;
		for (Block block : this.addedBlocks) {
			states += block.getStateDefinition().getPossibleStates().size();
		}
		this.addedBlocks.clear();
		LazyBlockStateStats.recordDeferred(blocks, states);
		double ms = (System.nanoTime() - this.warpthread$bakeStartNanos) / 1_000_000.0;
		WarpThread.LOGGER.info(
			"[WarpThread] Deferred BlockState.initCache (lazy on-demand): blocks={}, states={} in {} ms.",
			blocks, states, String.format(Locale.ROOT, "%.1f", ms)
		);
	}

	@Inject(method = "onBake", at = @At("RETURN"))
	private void warpthread$finishOnBakeTiming(Registry<Block> registry, CallbackInfo ci) {
		double totalMs = (System.nanoTime() - this.warpthread$bakeStartNanos) / 1_000_000.0;
		if (totalMs >= 20.0) {
			WarpThreadRuntime.profiler().recordInitPhase("BlockCallbacks.onBake (total)", totalMs);
		}
	}
}
