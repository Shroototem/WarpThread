package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandle;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import net.neoforged.bus.GeneratedEventListener;
import net.neoforged.bus.LockHelper;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;
import org.junit.jupiter.api.Test;

class FastBusLockHelperTest {
	@Test
	void preservesExistingEntriesAndLockHelperSemantics() {
		LockHelper<String, Integer> helper = LockHelper.withHashMap();
		assertEquals(1, helper.computeIfAbsent("a", k -> 1));
		assertEquals(2, helper.computeIfAbsent("b", k -> 2));

		assertTrue(FastBusLockHelper.optimize(helper));
		assertFalse(FastBusLockHelper.optimize(helper));

		assertEquals(1, helper.get("a"));
		assertEquals(2, helper.get("b"));
		assertNull(helper.get("missing"));
		assertNull(helper.get(null));
		assertTrue(helper.containsKey("a"));
		assertFalse(helper.containsKey("missing"));
		assertFalse(helper.containsKey(null));

		assertEquals(3, helper.computeIfAbsent("c", k -> 3));
		assertEquals(3, helper.get("c"));
		assertEquals(40, helper.computeIfAbsent("d", k -> 4, v -> v * 10));
		assertEquals(40, helper.get("d"));

		helper.clearAll();
		assertNull(helper.get("a"));
		assertEquals(9, helper.computeIfAbsent("a", k -> 9));
		assertEquals(9, helper.get("a"));
	}

	@Test
	void supportsConcurrentComputeIfAbsent() throws Exception {
		LockHelper<Integer, String> helper = LockHelper.withIdentityHashMap();
		assertTrue(FastBusLockHelper.optimize(helper));

		int threads = 8;
		int keys = 500;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			CountDownLatch ready = new CountDownLatch(threads);
			CountDownLatch go = new CountDownLatch(1);
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < threads; t++) {
				int tid = t;
				futures.add(pool.submit(() -> {
					ready.countDown();
					go.await();
					for (int i = 0; i < keys; i++) {
						Integer key = Integer.valueOf((i + tid * 37) % keys);
						String val = helper.computeIfAbsent(key, k -> "v" + k);
						assertEquals("v" + key, val);
					}
					return null;
				}));
			}
			ready.await();
			go.countDown();
			for (Future<?> f : futures) {
				f.get();
			}
			for (int i = 0; i < keys; i++) {
				assertEquals("v" + i, helper.get(Integer.valueOf(i)));
			}
		} finally {
			pool.shutdownNow();
		}
	}

	private static final class SampleEvent extends Event {
		final String tag;

		SampleEvent(String tag) {
			this.tag = tag;
		}
	}

	private static final AtomicReference<String> STATIC_SEEN = new AtomicReference<>();

	@SuppressWarnings("unused")
	private static void onStaticEvent(SampleEvent e) {
		STATIC_SEEN.set(e.tag);
	}

	@SuppressWarnings("unused")
	private static void onThrowingEvent(SampleEvent e) {
		throw new IllegalStateException("boom:" + e.tag);
	}

	private static final class Receiver {
		String seen;

		@SuppressWarnings("unused")
		void onInstanceEvent(SampleEvent e) {
			this.seen = e.tag;
		}
	}

	@Test
	void directListenerFactoryInvokesStaticInstanceAndRethrowsUnwrapped() throws Throwable {
		Method staticMethod = FastBusLockHelperTest.class.getDeclaredMethod("onStaticEvent", SampleEvent.class);
		MethodHandle staticFactory = FastBusLockHelper.createDirectListenerFactory(staticMethod);
		assertNotNull(staticFactory);
		EventListener staticListener = (EventListener) staticFactory.invoke();
		assertTrue(staticListener instanceof GeneratedEventListener);
		assertSame(staticListener, (EventListener) staticFactory.invoke());
		STATIC_SEEN.set(null);
		staticListener.invoke(new SampleEvent("hello"));
		assertEquals("hello", STATIC_SEEN.get());

		Method instanceMethod = Receiver.class.getDeclaredMethod("onInstanceEvent", SampleEvent.class);
		MethodHandle instanceFactory = FastBusLockHelper.createDirectListenerFactory(instanceMethod);
		assertNotNull(instanceFactory);
		Receiver receiver = new Receiver();
		EventListener instanceListener = (EventListener) instanceFactory.invoke(receiver);
		assertTrue(instanceListener instanceof GeneratedEventListener);
		instanceListener.invoke(new SampleEvent("world"));
		assertEquals("world", receiver.seen);

		Method throwingMethod = FastBusLockHelperTest.class.getDeclaredMethod("onThrowingEvent", SampleEvent.class);
		MethodHandle throwingFactory = FastBusLockHelper.createDirectListenerFactory(throwingMethod);
		EventListener throwingListener = (EventListener) throwingFactory.invoke();
		IllegalStateException ex = assertThrows(IllegalStateException.class,
			() -> throwingListener.invoke(new SampleEvent("err")));
		assertEquals("boom:err", ex.getMessage());
	}
}
