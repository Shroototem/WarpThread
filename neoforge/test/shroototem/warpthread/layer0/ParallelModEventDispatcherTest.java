package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class ParallelModEventDispatcherTest {
	@Test
	void detectsRenderThreadViolationsAcrossCauseChain() {
		assertTrue(ParallelModEventDispatcher.isRenderThreadViolation(
			new IllegalStateException("Rendersystem called from wrong thread")
		));
		assertTrue(ParallelModEventDispatcher.isRenderThreadViolation(
			new RuntimeException("wrapper", new IllegalStateException("Must be invoked on Render thread"))
		));
		assertTrue(ParallelModEventDispatcher.isRenderThreadViolation(
			new IllegalStateException("GLFW may only be used on the main thread")
		));
		assertTrue(ParallelModEventDispatcher.isRenderThreadViolation(
			new IllegalStateException("No context is current or a context that is current on another thread")
		));
		assertTrue(ParallelModEventDispatcher.isRenderThreadViolation(
			new IllegalStateException("OpenGL error during shader compile")
		));
	}

	@Test
	void ignoresUnrelatedExceptionsAndHandlesNullOrCycles() {
		assertFalse(ParallelModEventDispatcher.isRenderThreadViolation(null));
		assertFalse(ParallelModEventDispatcher.isRenderThreadViolation(new NullPointerException("missing foo")));
		assertFalse(ParallelModEventDispatcher.isRenderThreadViolation(new IllegalArgumentException()));

		RuntimeException a = new RuntimeException("a");
		RuntimeException b = new RuntimeException("b", a);
		a.initCause(b);
		assertFalse(ParallelModEventDispatcher.isRenderThreadViolation(a));
	}

	@Test
	void buildAcyclicPredecessorsDropsForwardOrSelfEdgesAndDeduplicates() {
		int[][] preds = ParallelModEventDispatcher.buildAcyclicPredecessors(
			4,
			List.of(
				new int[]{0, 2},
				new int[]{0, 2}, // duplicate
				new int[]{1, 2},
				new int[]{3, 1}, // backward cycle candidate - must be dropped
				new int[]{2, 2}  // self-edge - must be dropped
			)
		);
		assertArrayEquals(new int[]{}, preds[0]);
		assertArrayEquals(new int[]{}, preds[1]);
		assertArrayEquals(new int[]{0, 1}, preds[2]);
		assertArrayEquals(new int[]{}, preds[3]);
	}
}
