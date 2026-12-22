package shroototem.warpthread.mixin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.SimpleReloadInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.WarpThreadRuntime;

@Mixin(SimpleReloadInstance.class)
public abstract class SimpleReloadInstanceMixin {
	@Unique
	private static volatile MethodHandle warpthread$stateFactoryCreate;

	@Unique
	private static MethodHandle warpthread$getStateFactoryCreate() {
		MethodHandle handle = warpthread$stateFactoryCreate;
		if (handle != null) {
			return handle;
		}
		try {
			Class<?> factoryClass = Class.forName(
				"net.minecraft.server.packs.resources.SimpleReloadInstance$StateFactory"
			);
			Method method = factoryClass.getMethod(
				"create",
				PreparableReloadListener.SharedState.class,
				PreparableReloadListener.PreparationBarrier.class,
				PreparableReloadListener.class,
				Executor.class,
				Executor.class
			);
			method.setAccessible(true);
			handle = MethodHandles.lookup().unreflect(method);
			warpthread$stateFactoryCreate = handle;
			return handle;
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException("Failed to resolve SimpleReloadInstance$StateFactory.create", e);
		}
	}

	@Unique
	@SuppressWarnings("unchecked")
	private static CompletableFuture<Object> warpthread$invokeFactory(
		Object factory,
		PreparableReloadListener.SharedState sharedState,
		PreparableReloadListener.PreparationBarrier barrier,
		PreparableReloadListener listener,
		Executor backgroundExecutor,
		Executor gameExecutor
	) {
		try {
			return (CompletableFuture<Object>) warpthread$getStateFactoryCreate().invoke(
				factory, sharedState, barrier, listener, backgroundExecutor, gameExecutor
			);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new RuntimeException(t);
		}
	}

	@Redirect(
		method = "prepareTasks",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/server/packs/resources/SimpleReloadInstance$StateFactory;create(Lnet/minecraft/server/packs/resources/PreparableReloadListener$SharedState;Lnet/minecraft/server/packs/resources/PreparableReloadListener$PreparationBarrier;Lnet/minecraft/server/packs/resources/PreparableReloadListener;Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"
		)
	)
	private CompletableFuture<Object> warpthread$profileReloadListener(
		@Coerce Object factory,
		PreparableReloadListener.SharedState sharedState,
		PreparableReloadListener.PreparationBarrier barrier,
		PreparableReloadListener listener,
		Executor backgroundExecutor,
		Executor gameExecutor
	) {
		if (WarpThreadRuntime.isBootCompleted()) {
			return warpthread$invokeFactory(factory, sharedState, barrier, listener, backgroundExecutor, gameExecutor);
		}
		long startNanos = System.nanoTime();
		AtomicLong prepEndNanos = new AtomicLong(-1L);
		AtomicLong applyStartNanos = new AtomicLong(-1L);

		PreparableReloadListener.PreparationBarrier timedBarrier = new PreparableReloadListener.PreparationBarrier() {
			@Override
			public <T> CompletableFuture<T> wait(T preparedObject) {
				prepEndNanos.compareAndSet(-1L, System.nanoTime());
				return barrier.wait(preparedObject).thenApply(value -> {
					applyStartNanos.compareAndSet(-1L, System.nanoTime());
					return value;
				});
			}
		};

		CompletableFuture<Object> future = warpthread$invokeFactory(
			factory, sharedState, timedBarrier, listener, backgroundExecutor, gameExecutor
		);
		future.whenComplete((_, _) -> {
			long endNanos = System.nanoTime();
			long pEnd = prepEndNanos.get();
			long aStart = applyStartNanos.get();
			double totalMs = Math.max(0.0, (endNanos - startNanos) / 1_000_000.0);
			double prepMs = pEnd > 0L ? Math.max(0.0, (pEnd - startNanos) / 1_000_000.0) : totalMs;
			double applyMs = aStart > 0L ? Math.max(0.0, (endNanos - aStart) / 1_000_000.0) : 0.0;
			WarpThreadRuntime.profiler().recordReloadListener(listener.getName(), prepMs, applyMs, totalMs);
		});
		return future;
	}
}
