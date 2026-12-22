package shroototem.warpthread.layer2;

import java.util.concurrent.atomic.LongAdder;

public final class LazyBlockStateStats {
	private static final LongAdder DEFERRED_BLOCKS = new LongAdder();
	private static final LongAdder DEFERRED_STATES = new LongAdder();
	private static final LongAdder INITIALIZED_STATES = new LongAdder();

	private LazyBlockStateStats() {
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
