package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class LazyBlockStateStatsTest {
	@Test
	void tracksDeferredAndInitializedCountsAndFormatsSummary() {
		LazyBlockStateStats.resetForTesting();
		LazyBlockStateStats.recordDeferred(0, 27_000);
		LazyBlockStateStats.recordDeferred(32_414, 780_554);
		LazyBlockStateStats.recordInitialized();
		LazyBlockStateStats.recordInitialized();

		assertEquals(32_414L, LazyBlockStateStats.deferredBlocks());
		assertEquals(807_554L, LazyBlockStateStats.deferredStates());
		assertEquals(2L, LazyBlockStateStats.initializedStates());

		String formatted = LazyBlockStateStats.formatStats();
		assertTrue(formatted.contains("deferredBlocks=32414"));
		assertTrue(formatted.contains("deferredStates=807554"));
		assertTrue(formatted.contains("initializedOnBoot=2"));
	}
}
