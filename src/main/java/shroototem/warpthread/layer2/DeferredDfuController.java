package shroototem.warpthread.layer2;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.LayerState;

public final class DeferredDfuController {
	private final AtomicBoolean deferralActive = new AtomicBoolean(true);
	private final AtomicBoolean optimizationTriggered = new AtomicBoolean(false);
	private final AtomicBoolean deferredHit = new AtomicBoolean(false);
	private final Set<Object> deferredTypes = ConcurrentHashMap.newKeySet();
	private final List<Runnable> heldTasks = new ArrayList<>();
	private volatile double warmupMillis = -1.0;

	public boolean shouldDefer(LayerState layerState) {
		return layerState.isEnabled(LayerId.LAYER_2_ATLAS) && this.deferralActive.get();
	}

	public void deferTypes(Collection<?> types) {
		if (types != null && !types.isEmpty()) {
			this.deferredTypes.addAll(types);
			this.deferredHit.set(true);
		}
	}

	/** For game versions that start this work by themselves: collects it until the menu is there. */
	public Executor hold(Executor original) {
		return task -> {
			synchronized (this.heldTasks) {
				if (this.deferralActive.get()) {
					this.heldTasks.add(task);
					this.deferredHit.set(true);
					return;
				}
			}
			original.execute(task);
		};
	}

	private List<Runnable> takeHeld() {
		synchronized (this.heldTasks) {
			List<Runnable> tasks = List.copyOf(this.heldTasks);
			this.heldTasks.clear();
			return tasks;
		}
	}

	public boolean wasDeferred() {
		return this.deferredHit.get();
	}

	public boolean isOptimizationTriggered() {
		return this.optimizationTriggered.get();
	}

	public int deferredTypeCount() {
		return this.deferredTypes.size();
	}

	public void recordWarmupMillis(double ms) {
		this.warmupMillis = ms;
	}

	public double warmupMillis() {
		return this.warmupMillis;
	}

	public void triggerDeferredOptimizationAsync(Consumer<Set<Object>> optimizer, Logger logger) {
		if (!this.optimizationTriggered.compareAndSet(false, true)) {
			return;
		}
		this.deferralActive.set(false);
		List<Runnable> held = takeHeld();
		if (this.deferredTypes.isEmpty() && held.isEmpty()) {
			return;
		}
		Set<Object> snapshot = Set.copyOf(this.deferredTypes);
		Thread worker = new Thread(() -> {
			try {
				held.forEach(Runnable::run);
				if (!snapshot.isEmpty()) {
					optimizer.accept(snapshot);
				}
			} catch (Throwable t) {
				if (logger != null) {
					logger.warn("[WarpThread] Deferred DFU optimization failed (non-fatal): {}", t.getMessage());
				}
			}
		}, "WarpThread-DeferredDFU");
		worker.setDaemon(true);
		worker.setPriority(Thread.MIN_PRIORITY);
		worker.start();
	}
}
