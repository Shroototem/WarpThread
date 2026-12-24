package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.Test;

class LongestChainFirstTest {
	/** Builds the futures the way the loader does. */
	private static CompletableFuture<Void> dispatch(int[][] predecessors, Executor executor, IntConsumer work) {
		List<CompletableFuture<Void>> futures = new ArrayList<>();
		for (int i = 0; i < predecessors.length; i++) {
			int index = i;
			CompletableFuture<?>[] before = Arrays.stream(predecessors[i]).mapToObj(futures::get).toArray(CompletableFuture[]::new);
			futures.add(CompletableFuture.allOf(before).handleAsync((result, error) -> {
				work.accept(index);
				return null;
			}, executor));
		}
		return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
	}

	private static int[][] randomGraph(Random random, int count) {
		int[][] predecessors = new int[count][];
		for (int i = 0; i < count; i++) {
			int links = i == 0 ? 0 : random.nextInt(4);
			predecessors[i] = random.ints(links, 0, Math.max(1, i)).distinct().toArray();
		}
		return predecessors;
	}

	@Test
	void startsTheLongestChainFirst() {
		// 0..3 stand alone, 4 -> 5 is short, 6 -> 7 -> 8 ends with the slow one.
		int[][] predecessors = {{}, {}, {}, {}, {}, {4}, {}, {6}, {7}};
		long[] costs = {5, 6, 7, 8, 1, 10, 1, 1, 100};
		List<Runnable> tickets = new ArrayList<>();
		List<Integer> order = new ArrayList<>();
		LongestChainFirst executor = new LongestChainFirst(tickets::add, 1, () -> new LongestChainFirst.Plan(predecessors, costs));
		CompletableFuture<Void> all = dispatch(predecessors, executor, order::add);
		assertTrue(tickets.isEmpty());
		executor.start();
		executor.start();
		while (!tickets.isEmpty()) {
			tickets.removeFirst().run();
		}
		assertTrue(all.isDone());
		assertEquals(List.of(6, 7, 8, 4, 5, 3, 2, 1, 0), order);
	}

	@Test
	void knowsWhichTaskIsWhichWithOneWorker() {
		Random random = new Random(7);
		for (int round = 0; round < 200; round++) {
			int[][] predecessors = randomGraph(random, 60);
			long[] costs = random.longs(60, 1, 1_000_000).toArray();
			List<Runnable> tickets = new ArrayList<>();
			List<Integer> order = new ArrayList<>();
			LongestChainFirst executor = new LongestChainFirst(tickets::add, 1, () -> new LongestChainFirst.Plan(predecessors, costs));
			dispatch(predecessors, executor, order::add);
			executor.start();
			while (!tickets.isEmpty()) {
				tickets.removeFirst().run();
			}
			assertEquals(bestOrder(predecessors, costs), order, "round " + round);
		}
	}

	private static List<Integer> bestOrder(int[][] predecessors, long[] costs) {
		long[] chains = costs.clone();
		for (int i = chains.length - 1; i >= 0; i--) {
			long longest = 0;
			for (int j = i + 1; j < chains.length; j++) {
				int before = i;
				if (Arrays.stream(predecessors[j]).anyMatch(p -> p == before)) {
					longest = Math.max(longest, chains[j]);
				}
			}
			chains[i] += longest;
		}
		List<Integer> order = new ArrayList<>();
		while (order.size() < chains.length) {
			int best = -1;
			for (int i = 0; i < chains.length; i++) {
				if (!order.contains(i) && Arrays.stream(predecessors[i]).allMatch(order::contains) && (best < 0 || chains[i] > chains[best])) {
					best = i;
				}
			}
			order.add(best);
		}
		return order;
	}

	@Test
	void runsEverythingOnceAndNeverTooEarlyWithManyWorkers() throws Exception {
		Random random = new Random(11);
		ExecutorService workers = Executors.newWorkStealingPool(8);
		try {
			for (int round = 0; round < 60; round++) {
				int[][] predecessors = randomGraph(random, 300);
				AtomicIntegerArray runs = new AtomicIntegerArray(300);
				AtomicIntegerArray tooEarly = new AtomicIntegerArray(1);
				LongestChainFirst executor = new LongestChainFirst(workers, 6,
					() -> new LongestChainFirst.Plan(predecessors, new Random(3).longs(300, 1, 1000).toArray()));
				CompletableFuture<Void> all = dispatch(predecessors, executor, index -> {
					for (int before : predecessors[index]) {
						if (runs.get(before) != 1) {
							tooEarly.incrementAndGet(0);
						}
					}
					runs.incrementAndGet(index);
				});
				executor.start();
				all.get(20, TimeUnit.SECONDS);
				assertEquals(0, tooEarly.get(0));
				for (int i = 0; i < 300; i++) {
					assertEquals(1, runs.get(i));
				}
			}
		} finally {
			workers.shutdown();
		}
	}

	@Test
	void stillRunsEverythingWithoutAPlan() throws Exception {
		int[][] predecessors = {{}, {0}, {0, 1}, {}};
		AtomicIntegerArray runs = new AtomicIntegerArray(4);
		ExecutorService workers = Executors.newFixedThreadPool(2);
		try {
			LongestChainFirst executor = new LongestChainFirst(workers, 2, () -> {
				throw new IllegalStateException();
			});
			CompletableFuture<Void> all = dispatch(predecessors, executor, runs::incrementAndGet);
			executor.start();
			all.get(20, TimeUnit.SECONDS);
		} finally {
			workers.shutdown();
		}
		for (int i = 0; i < 4; i++) {
			assertEquals(1, runs.get(i));
		}
	}
}
