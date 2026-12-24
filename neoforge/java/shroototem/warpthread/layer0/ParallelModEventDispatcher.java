package shroototem.warpthread.layer0;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.ModLoadingException;
import net.neoforged.fml.ModLoadingIssue;
import net.neoforged.fml.ModWorkManager;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforgespi.language.IModInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.WarpThreadRuntime;

public final class ParallelModEventDispatcher {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_PARALLEL_CORES = 4;
	private static final int MAX_CAUSE_DEPTH = 12;

	private static volatile List<ModContainer> cachedModsRef;
	private static volatile int[][] cachedPredecessors;

	private ParallelModEventDispatcher() {
	}

	public static <T extends Event & IModBusEvent> void postEventParallel(
		String phaseName,
		T event,
		boolean wrapContainer,
		boolean allowRenderThreadRetry
	) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)
			|| Runtime.getRuntime().availableProcessors() < MIN_PARALLEL_CORES
			|| ModLoader.hasErrors()) {
			fallbackSequential(event, wrapContainer);
			return;
		}
		ModList modList = ModList.get();
		if (modList == null) {
			fallbackSequential(event, wrapContainer);
			return;
		}
		List<ModContainer> mods = modList.getSortedMods();
		if (mods == null || mods.size() < 2) {
			fallbackSequential(event, wrapContainer);
			return;
		}

		Executor parallel = ModWorkManager.parallelExecutor();
		int[][] predecessors = getOrBuildPredecessors(mods);
		int count = mods.size();

		for (EventPriority priority : EventPriority.values()) {
			CompletableFuture<Void>[] futures = new CompletableFuture[count];
			ConcurrentLinkedQueue<ModContainer> renderRetries = new ConcurrentLinkedQueue<>();
			AtomicReference<Throwable> firstFatal = new AtomicReference<>();

			for (int i = 0; i < count; i++) {
				ModContainer mc = mods.get(i);
				int[] preds = predecessors[i];
				Runnable task = () -> {
					if (firstFatal.get() != null) {
						return;
					}
					IEventBus bus = mc.getEventBus();
					if (bus == null) {
						return;
					}
					ModLoadingContext ctx = ModLoadingContext.get();
					ctx.setActiveContainer(mc);
					try {
						bus.post(priority, event);
					} catch (Throwable t) {
						if (allowRenderThreadRetry && isRenderThreadViolation(t)) {
							LOGGER.debug("[WarpThread] Deferring {} ({}) for mod '{}' to render thread: {}",
								phaseName, priority, mc.getModId(), t.getMessage());
							renderRetries.add(mc);
						} else {
							Throwable wrapped = wrapFatal(event, mc, t);
							firstFatal.compareAndSet(null, wrapped);
						}
					} finally {
						ctx.setActiveContainer(null);
					}
				};

				if (preds.length == 0) {
					futures[i] = CompletableFuture.runAsync(task, parallel);
				} else if (preds.length == 1) {
					futures[i] = futures[preds[0]].thenRunAsync(task, parallel);
				} else {
					CompletableFuture<?>[] depFutures = new CompletableFuture<?>[preds.length];
					for (int p = 0; p < preds.length; p++) {
						depFutures[p] = futures[preds[p]];
					}
					futures[i] = CompletableFuture.allOf(depFutures).thenRunAsync(task, parallel);
				}
			}

			CompletableFuture.allOf(futures).join();

			Throwable fatal = firstFatal.get();
			if (fatal != null) {
				if (fatal instanceof RuntimeException re) {
					throw re;
				}
				if (fatal instanceof Error err) {
					throw err;
				}
				throw new RuntimeException(fatal);
			}

			if (!renderRetries.isEmpty()) {
				ModLoadingContext ctx = ModLoadingContext.get();
				for (ModContainer mc : renderRetries) {
					ctx.setActiveContainer(mc);
					try {
						mc.acceptEvent(priority, event);
					} finally {
						ctx.setActiveContainer(null);
					}
				}
			}
		}
	}

	private static <T extends Event & IModBusEvent> void fallbackSequential(T event, boolean wrapContainer) {
		if (wrapContainer) {
			ModLoader.postEventWrapContainerInModOrder(event);
		} else {
			ModLoader.postEvent(event);
		}
	}

	private static Throwable wrapFatal(Event event, ModContainer mc, Throwable t) {
		if (t instanceof ModLoadingException || t instanceof Error) {
			return t;
		}
		LOGGER.error("[WarpThread] Caught exception during parallel event {} dispatch for modid {}",
			event, mc.getModId(), t);
		return new ModLoadingException(
			ModLoadingIssue.error("fml.modloadingissue.errorduringevent", event.getClass().getName())
				.withAffectedMod(mc.getModInfo())
				.withCause(t)
		);
	}

	private static int[][] getOrBuildPredecessors(List<ModContainer> mods) {
		if (cachedModsRef == mods && cachedPredecessors != null) {
			return cachedPredecessors;
		}
		int count = mods.size();
		Map<String, Integer> indexByModId = new HashMap<>(count * 2);
		for (int i = 0; i < count; i++) {
			String id = mods.get(i).getModId();
			if (id != null && !id.isEmpty()) {
				indexByModId.putIfAbsent(id, i);
			}
		}

		List<Set<Integer>> predSets = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			predSets.add(new LinkedHashSet<>());
		}

		for (int i = 0; i < count; i++) {
			IModInfo info = mods.get(i).getModInfo();
			if (info == null) {
				continue;
			}
			List<? extends IModInfo.ModVersion> deps = info.getDependencies();
			if (deps == null || deps.isEmpty()) {
				continue;
			}
			for (IModInfo.ModVersion dep : deps) {
				if (dep == null) {
					continue;
				}
				Integer otherIdx = indexByModId.get(dep.getModId());
				if (otherIdx == null) {
					continue;
				}
				int target = otherIdx;
				IModInfo.Ordering ordering = dep.getOrdering();
				// Only add edges pointing strictly backward in the topological sort order to guarantee acyclicity.
				if (ordering == IModInfo.Ordering.AFTER && target < i) {
					predSets.get(i).add(target);
				} else if (ordering == IModInfo.Ordering.BEFORE && i < target) {
					predSets.get(target).add(i);
				}
			}
		}

		int[][] result = new int[count][];
		for (int i = 0; i < count; i++) {
			Set<Integer> s = predSets.get(i);
			if (s.isEmpty()) {
				result[i] = new int[0];
			} else {
				int[] arr = new int[s.size()];
				int idx = 0;
				for (Integer v : s) {
					arr[idx++] = v;
				}
				result[i] = arr;
			}
		}
		cachedPredecessors = result;
		cachedModsRef = mods;
		return result;
	}

	/**
	 * Builds strictly backward-pointing predecessor edges from explicit (fromModIndex -> toModIndex)
	 * ordering constraints so the resulting graph is always acyclic.
	 */
	static int[][] buildAcyclicPredecessors(int nodeCount, List<int[]> orderedEdges) {
		List<Set<Integer>> predSets = new ArrayList<>(nodeCount);
		for (int i = 0; i < nodeCount; i++) {
			predSets.add(new LinkedHashSet<>());
		}
		for (int[] edge : orderedEdges) {
			int before = edge[0];
			int after = edge[1];
			if (before >= 0 && after < nodeCount && before < after) {
				predSets.get(after).add(before);
			}
		}
		int[][] result = new int[nodeCount][];
		for (int i = 0; i < nodeCount; i++) {
			Set<Integer> s = predSets.get(i);
			int[] arr = new int[s.size()];
			int idx = 0;
			for (Integer v : s) {
				arr[idx++] = v;
			}
			result[i] = arr;
		}
		return result;
	}

	static boolean isRenderThreadViolation(Throwable t) {
		if (t == null) {
			return false;
		}
		Set<Throwable> visited = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
		Throwable current = t;
		int depth = 0;
		while (current != null && depth < MAX_CAUSE_DEPTH && visited.add(current)) {
			String msg = current.getMessage();
			if (msg != null) {
				String lower = msg.toLowerCase(Locale.ROOT);
				if (lower.contains("wrong thread")
					|| lower.contains("render thread")
					|| lower.contains("rendersystem")
					|| lower.contains("glfw")
					|| lower.contains("opengl")
					|| lower.contains("no context is current")) {
					return true;
				}
			}
			current = current.getCause();
			depth++;
		}
		return false;
	}
}
