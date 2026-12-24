package shroototem.warpthread.layer0;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * Hands the tasks of the loader's worker threads out in a better order. The loader builds all mods side by side
 * and only makes a mod wait for the ones it depends on. The ready ones are otherwise built in no useful order, so
 * a slow mod at the end of a long chain can start late, and then everything waits for that one mod. Here, the
 * ready task with the longest chain of work behind it goes first.
 *
 * <p>The loader alone still decides when a task is ready, so a mod never starts before the ones it depends on.
 * Every task that comes in is passed on exactly once. The loader does not say which mod a task is for. That is
 * worked out from the order in which the tasks arrive, and a wrong guess only makes the order less good.
 */
public final class LongestChainFirst implements Executor {
	private static final int UNKNOWN = -1;

	/** What has to be done, in the order in which the loader goes through it. */
	public record Plan(int[][] predecessors, long[] costs) {
	}

	private record Task(int index, long chain, long number, Runnable action) implements Comparable<Task> {
		@Override
		public int compareTo(Task other) {
			int byChain = Long.compare(other.chain, this.chain);
			return byChain != 0 ? byChain : Long.compare(this.number, other.number);
		}
	}

	private final Executor workers;
	private final Supplier<Plan> planner;
	private final Thread owner = Thread.currentThread();
	private final PriorityBlockingQueue<Task> ready = new PriorityBlockingQueue<>();
	private final AtomicLong numbers = new AtomicLong();
	/** The tasks that the current worker's task has made ready. */
	private final ThreadLocal<List<Runnable>> madeReady = new ThreadLocal<>();
	/** What the loader handed over so far. Only used by the thread that loads the mods. */
	private List<Runnable> firstTasks = new ArrayList<>();

	private volatile Schedule schedule;
	private final int maxWorkers;
	private final AtomicInteger active = new AtomicInteger();

	/** @param maxWorkers how many tasks may run at the same time */
	public LongestChainFirst(Executor workers, int maxWorkers, Supplier<Plan> planner) {
		this.workers = workers;
		this.maxWorkers = maxWorkers;
		this.planner = planner;
	}

	@Override
	public void execute(Runnable action) {
		List<Runnable> followers = this.madeReady.get();
		if (followers != null) {
			followers.add(action);
		} else if (Thread.currentThread() == this.owner && this.firstTasks != null) {
			this.firstTasks.add(action);
		} else {
			submit(UNKNOWN, 0L, action);
		}
	}

	/**
	 * Starts the tasks that are ready from the beginning. The thread that loads the mods must call this once it
	 * has handed over everything, and may call it as often as it likes.
	 */
	public void start() {
		if (Thread.currentThread() != this.owner || this.firstTasks == null || this.firstTasks.isEmpty()) {
			return;
		}
		List<Runnable> tasks = this.firstTasks;
		this.firstTasks = null;
		int[] roots = {};
		try {
			Schedule planned = new Schedule(this.planner.get());
			roots = planned.roots();
			this.schedule = planned;
		} catch (RuntimeException | LinkageError ignored) {
			// Everything still runs, in the order in which it comes in.
		}
		submitAll(tasks, roots, false);
	}

	/** How long the task at each position took, in nanoseconds, or 0 if that is not known. */
	public long[] measured() {
		Schedule planned = this.schedule;
		return planned == null ? new long[0] : planned.measured();
	}

	private void submitAll(List<Runnable> tasks, int[] indexes, boolean lastFirst) {
		int count = tasks.size();
		Schedule planned = this.schedule;
		boolean known = planned != null && indexes.length == count;
		long longest = 0L;
		if (planned != null && !known) {
			for (int index : indexes) {
				longest = Math.max(longest, planned.chains[index]);
			}
		}
		List<Task> batch = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			int index = known ? indexes[lastFirst ? count - 1 - i : i] : UNKNOWN;
			batch.add(new Task(index, known ? planned.chains[index] : longest, this.numbers.getAndIncrement(), tasks.get(i)));
		}
		// All of them before the first worker wakes up, so that it already takes the best one.
		this.ready.addAll(batch);
		for (int i = 0; i < count && addWorker(); i++) {
			// One worker for each new task, as long as there may be more of them.
		}
	}

	private void submit(int index, long chain, Runnable action) {
		this.ready.add(new Task(index, chain, this.numbers.getAndIncrement(), action));
		addWorker();
	}

	private boolean addWorker() {
		int running = this.active.get();
		while (running < this.maxWorkers) {
			if (this.active.compareAndSet(running, running + 1)) {
				this.workers.execute(this::work);
				return true;
			}
			running = this.active.get();
		}
		return false;
	}

	private void work() {
		try {
			for (Task task = this.ready.poll(); task != null; task = this.ready.poll()) {
				run(task);
			}
		} finally {
			this.active.decrementAndGet();
			// A task that came in after the last look, while this one still counted as a worker.
			if (!this.ready.isEmpty()) {
				addWorker();
			}
		}
	}

	private void run(Task task) {
		List<Runnable> outer = this.madeReady.get();
		List<Runnable> followers = new ArrayList<>();
		this.madeReady.set(followers);
		long start = System.nanoTime();
		try {
			task.action.run();
		} finally {
			if (outer == null) {
				this.madeReady.remove();
			} else {
				this.madeReady.set(outer);
			}
			Schedule planned = this.schedule;
			int[] next = {};
			if (planned != null && task.index != UNKNOWN) {
				next = planned.finished(task.index, System.nanoTime() - start);
			}
			if (!followers.isEmpty()) {
				// A finished future calls the ones that wait for it in reverse order.
				submitAll(followers, next, true);
			}
		}
	}

	private static final class Schedule {
		final long[] chains;
		private final int[][] predecessors;
		private final int[][] successors;
		private final AtomicIntegerArray open;
		private final AtomicLongArray nanos;

		Schedule(Plan plan) {
			int count = plan.predecessors().length;
			this.predecessors = plan.predecessors();
			this.open = new AtomicIntegerArray(count);
			this.nanos = new AtomicLongArray(count);
			int[] followers = new int[count];
			for (int i = 0; i < count; i++) {
				this.open.set(i, this.predecessors[i].length);
				for (int predecessor : this.predecessors[i]) {
					if (predecessor >= i) {
						throw new IllegalArgumentException("Task " + i + " comes before " + predecessor + ", which it waits for");
					}
					followers[predecessor]++;
				}
			}
			this.successors = new int[count][];
			for (int i = 0; i < count; i++) {
				this.successors[i] = new int[followers[i]];
			}
			this.chains = plan.costs().clone();
			for (int i = count - 1; i >= 0; i--) {
				long longest = 0L;
				for (int successor : this.successors[i]) {
					longest = Math.max(longest, this.chains[successor]);
				}
				this.chains[i] += longest;
				for (int predecessor : this.predecessors[i]) {
					this.successors[predecessor][--followers[predecessor]] = i;
				}
			}
		}

		int[] roots() {
			return IntStream.range(0, this.predecessors.length).filter(i -> this.predecessors[i].length == 0).toArray();
		}

		/** @return the tasks that waited for this one last, in the order in which the loader goes through them */
		int[] finished(int index, long time) {
			this.nanos.set(index, Math.max(1L, time));
			int[] next = new int[this.successors[index].length];
			int count = 0;
			for (int successor : this.successors[index]) {
				if (this.open.decrementAndGet(successor) == 0) {
					next[count++] = successor;
				}
			}
			return Arrays.copyOf(next, count);
		}

		long[] measured() {
			long[] result = new long[this.nanos.length()];
			Arrays.setAll(result, this.nanos::get);
			return result;
		}
	}
}
