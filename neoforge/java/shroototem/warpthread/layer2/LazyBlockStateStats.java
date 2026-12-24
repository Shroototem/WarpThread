package shroototem.warpthread.layer2;

import java.util.concurrent.atomic.LongAdder;

public final class LazyBlockStateStats {
	private static final LongAdder DEFERRED_BLOCKS = new LongAdder();
	private static final LongAdder DEFERRED_STATES = new LongAdder();
	private static final LongAdder INITIALIZED_STATES = new LongAdder();

	// Since 26.3 the game itself leaves the states alone until the registries are complete.
	//? if >=26.3 {
	private static volatile boolean ours = true;
	//?} else
	//private static volatile boolean ours;

	private LazyBlockStateStats() {
	}

	/** Called once the game leaves the first preparation of its block states to WarpThread. */
	public static void take() {
		ours = true;
	}

	/** False if another mod takes care of this in its own way. Then WarpThread keeps out of it completely. */
	public static boolean isOurs() {
		return ours;
	}

	public static void recordDeferred(int blocks, int states) {
		if (blocks > 0) {
			DEFERRED_BLOCKS.add(blocks);
		}
		if (states > 0) {
			DEFERRED_STATES.add(states);
		}
	}

	public static void recordInitialized() {
		INITIALIZED_STATES.increment();
	}

	public static long deferredBlocks() {
		return DEFERRED_BLOCKS.sum();
	}

	public static long deferredStates() {
		return DEFERRED_STATES.sum();
	}

	public static long initializedStates() {
		return INITIALIZED_STATES.sum();
	}

	public static void resetForTesting() {
		DEFERRED_BLOCKS.reset();
		DEFERRED_STATES.reset();
		INITIALIZED_STATES.reset();
	}

	public static String formatStats() {
		return "Lazy BlockState Cache  : deferredBlocks=" + DEFERRED_BLOCKS.sum()
			+ ", deferredStates=" + DEFERRED_STATES.sum()
			+ ", initializedOnBoot=" + INITIALIZED_STATES.sum();
	}
}
