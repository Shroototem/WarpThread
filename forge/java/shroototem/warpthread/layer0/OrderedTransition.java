package shroototem.warpthread.layer0;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import net.minecraftforge.fml.IModStateTransition;
import net.minecraftforge.fml.ModLoadingStage;
import net.minecraftforge.fml.ThreadSelector;
import net.minecraftforge.fml.event.IModBusEvent;

/** One of Forge's steps with every answer passed on, so that Forge's own way to carry it out can still be used. */
public record OrderedTransition(IModStateTransition step) implements IModStateTransition {
	@Override
	public BiFunction<ModLoadingStage, Throwable, ModLoadingStage> nextModLoadingStage() {
		return this.step.nextModLoadingStage();
	}

	@Override
	//? if >=1.21.6 {
	public <T extends IModBusEvent> EventGenerator<T> eventFunction() {
	//?} else
	//public <T extends net.minecraftforge.eventbus.api.Event & IModBusEvent> EventGenerator<T> eventFunction() {
		return this.step.eventFunction();
	}

	@Override
	public ThreadSelector threadSelector() {
		return this.step.threadSelector();
	}

	@Override
	public BiFunction<Executor, CompletableFuture<Void>, CompletableFuture<Void>> finalActivityGenerator() {
		return this.step.finalActivityGenerator();
	}
}
