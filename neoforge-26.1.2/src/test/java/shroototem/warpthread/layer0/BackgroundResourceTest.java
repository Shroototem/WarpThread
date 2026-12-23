package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
class BackgroundResourceTest {
	private static final class Thing implements AutoCloseable {
		private final CountDownLatch closed = new CountDownLatch(1);

		@Override
		public void close() {
			this.closed.countDown();
		}
	}

	private static void waitFor(CountDownLatch latch) {
		try {
			assertTrue(latch.await(10, TimeUnit.SECONDS));
		} catch (InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	@Test
	void isMissingUntilReadyAndThenHandedOut() {
		BackgroundResource<Thing> resource = new BackgroundResource<>();
		CountDownLatch go = new CountDownLatch(1);
		Thing thing = new Thing();
		List<Thing> seen = Collections.synchronizedList(new ArrayList<>());
		resource.open("test", true, () -> {
			waitFor(go);
			return thing;
		});
		resource.whenReady(seen::add);
		assertNull(resource.get());
		assertTrue(seen.isEmpty());
		go.countDown();
		assertSame(thing, resource.await());
		assertSame(thing, resource.get());
		resource.whenReady(seen::add);
		assertTrue(seen.contains(thing));
	}

	@Test
	void waitingNeverHangs() {
		BackgroundResource<Thing> neverOpened = new BackgroundResource<>();
		assertNull(neverOpened.await());
		neverOpened.close(1000);

		BackgroundResource<Thing> failed = new BackgroundResource<>();
		List<Thing> seen = new ArrayList<>();
		failed.open("test", true, () -> null);
		assertNull(failed.await());
		failed.whenReady(seen::add);
		assertTrue(seen.isEmpty());
	}

	@Test
	void closingWhileOpeningClosesTheLateResult() {
		BackgroundResource<Thing> resource = new BackgroundResource<>();
		CountDownLatch go = new CountDownLatch(1);
		Thing thing = new Thing();
		resource.open("test", true, () -> {
			waitFor(go);
			return thing;
		});
		resource.close(1);
		go.countDown();
		waitFor(thing.closed);
		assertNull(resource.await());
	}

	@Test
	void canOpenOnTheCallingThreadAndOnlyOnce() {
		BackgroundResource<Thing> resource = new BackgroundResource<>();
		Thing thing = new Thing();
		List<Thread> threads = new ArrayList<>();
		resource.open("test", false, () -> {
			threads.add(Thread.currentThread());
			return thing;
		});
		resource.open("test", false, Thing::new);
		assertEquals(List.of(Thread.currentThread()), threads);
		assertSame(thing, resource.get());
		resource.close(1000);
		waitFor(thing.closed);
		assertNull(resource.get());
	}
}
