package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.concurrent.Executor;
import net.neoforged.neoforge.internal.CommonModLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.ModBuildOrder;

@Mixin(CommonModLoader.class)
public abstract class CommonModLoaderMixin {
	@Unique
	private static final String TARGET_GATHER =
		"Lnet/neoforged/fml/ModLoader;gatherAndInitializeMods(Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;)V";
	@Unique
	private static final String TARGET_RUN_INIT =
		"Lnet/neoforged/fml/ModLoader;runInitTask(Ljava/lang/String;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;Ljava/lang/Runnable;)V";
	@Unique
	private static final String TARGET_DISPATCH_PARALLEL =
		"Lnet/neoforged/fml/ModLoader;dispatchParallelEvent(Ljava/lang/String;Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;Ljava/lang/Runnable;Ljava/util/function/BiFunction;)V";

	@Unique
	private static final ThreadLocal<long[]> WARPTHREAD$TIMERS = ThreadLocal.withInitial(() -> new long[2]);

	@Unique
	private static void warpthread$markStart(int slot) {
		WARPTHREAD$TIMERS.get()[slot] = System.nanoTime();
	}

	@Unique
	private static void warpthread$markEnd(int slot, String name) {
		long start = WARPTHREAD$TIMERS.get()[slot];
		if (start > 0L) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			WarpThreadRuntime.profiler().recordInitPhase(name, ms);
			WARPTHREAD$TIMERS.get()[slot] = 0L;
		}
	}

	// ---- begin(Runnable, boolean) ----

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_GATHER, shift = At.Shift.BEFORE))
	private static void warpthread$beforeModConstruction(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markStart(0);
	}

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_GATHER, shift = At.Shift.AFTER))
	private static void warpthread$afterModConstruction(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markEnd(0, "ModConstruction");
	}

	@WrapOperation(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_GATHER), require = 0)
	private static void warpthread$buildLongestChainFirst(
		Executor syncExecutor,
		Executor parallelExecutor,
		Runnable periodicTask,
		Operation<Void> original
	) {
		ModBuildOrder order = LoaderHooks.createModBuildOrder(parallelExecutor);
		if (order == null) {
			original.call(syncExecutor, parallelExecutor, periodicTask);
			return;
		}
		original.call(syncExecutor, order.executor(), order.startingWith(periodicTask));
		order.save();
	}

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 0, shift = At.Shift.BEFORE))
	private static void warpthread$beforeRegistryInit(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markStart(0);
		WarpThreadRuntime.startLayer2PreloadAsync();
	}

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 0, shift = At.Shift.AFTER))
	private static void warpthread$afterRegistryInit(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markEnd(0, "RegistryInit");
	}

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 1, shift = At.Shift.BEFORE))
	private static void warpthread$beforeConfigLoading(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markStart(0);
	}

	@Inject(method = "begin(Ljava/lang/Runnable;Z)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 1, shift = At.Shift.AFTER))
	private static void warpthread$afterConfigLoading(Runnable task, boolean datagen, CallbackInfo ci) {
		warpthread$markEnd(0, "ConfigLoading");
	}

	// ---- load(Runnable) ----

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 0, shift = At.Shift.BEFORE))
	private static void warpthread$beforeCommonSetup(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 0, shift = At.Shift.AFTER))
	private static void warpthread$afterCommonSetup(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "CommonSetup");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 1, shift = At.Shift.BEFORE))
	private static void warpthread$beforeSidedSetup(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 1, shift = At.Shift.AFTER))
	private static void warpthread$afterSidedSetup(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "SidedSetup");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 0, shift = At.Shift.BEFORE))
	private static void warpthread$beforeRegistrationEvents(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 0, shift = At.Shift.AFTER))
	private static void warpthread$afterRegistrationEvents(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "RegistrationEvents");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 2, shift = At.Shift.BEFORE))
	private static void warpthread$beforeEnqueueImc(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 2, shift = At.Shift.AFTER))
	private static void warpthread$afterEnqueueImc(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "EnqueueIMC");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 3, shift = At.Shift.BEFORE))
	private static void warpthread$beforeProcessImc(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 3, shift = At.Shift.AFTER))
	private static void warpthread$afterProcessImc(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "ProcessIMC");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 4, shift = At.Shift.BEFORE))
	private static void warpthread$beforeLoadComplete(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_DISPATCH_PARALLEL, ordinal = 4, shift = At.Shift.AFTER))
	private static void warpthread$afterLoadComplete(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "LoadComplete");
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 1, shift = At.Shift.BEFORE))
	private static void warpthread$beforeNetworkRegistryLock(Runnable task, CallbackInfo ci) {
		warpthread$markStart(1);
	}

	@Inject(method = "load(Ljava/lang/Runnable;)V", at = @At(value = "INVOKE", target = TARGET_RUN_INIT, ordinal = 1, shift = At.Shift.AFTER))
	private static void warpthread$afterNetworkRegistryLock(Runnable task, CallbackInfo ci) {
		warpthread$markEnd(1, "NetworkRegistryLock");
	}
}
