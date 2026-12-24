package shroototem.warpthread.mixin;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import net.minecraftforge.fml.IModStateTransition;
import net.minecraftforge.fml.ModLoadingStage;
import net.minecraftforge.fml.loading.progress.ProgressMeter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.layer0.ModBuildOrder;
import shroototem.warpthread.layer0.OrderedTransition;

/** Has the mods with the longest chain of work behind them built first. */
@Mixin(targets = "net.minecraftforge.fml.core.ParallelTransition", remap = false)
public abstract class ParallelTransitionMixin implements IModStateTransition {
	@Shadow
	@Final
	private ModLoadingStage stage;

	@Override
	public CompletableFuture<Void> build(
		String name,
		Executor syncExecutor,
		Executor parallelExecutor,
		ProgressMeter progress,
		Function<Executor, CompletableFuture<Void>> before,
		Function<Executor, CompletableFuture<Void>> after
	) {
		ModBuildOrder order = this.stage == ModLoadingStage.CONSTRUCT ? LoaderHooks.createModBuildOrder(parallelExecutor) : null;
		// The way every step is carried out unless it says otherwise, which this one does not.
		IModStateTransition step = new OrderedTransition(this);
		if (order == null) {
			return step.build(name, syncExecutor, parallelExecutor, progress, before, after);
		}
		CompletableFuture<Void> built;
		try {
			built = step.build(name, syncExecutor, order.executor(), progress, before, after);
		} finally {
			order.start();
		}
		return built.whenComplete((result, problem) -> order.save());
	}
}
