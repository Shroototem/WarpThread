package shroototem.warpthread.layer4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class OnDemandMapTest {
	private final AtomicInteger made = new AtomicInteger();

	private OnDemandMap<Integer, String, String> lazy(int ready, int pending) {
		Map<Integer, String> r = new HashMap<>();
		Map<Integer, String> p = new HashMap<>();
		for (int i = 0; i < ready; i++) {
			r.put(i, "v" + i);
		}
		for (int i = ready; i < ready + pending; i++) {
			p.put(i, "" + i);
		}
		return new OnDemandMap<>(r, p) {
			@Override
			protected String make(Integer key, String source) {
				made.incrementAndGet();
				return "v" + source;
			}
		};
	}

	private static Map<Integer, String> plain(int size) {
		Map<Integer, String> map = new HashMap<>();
		for (int i = 0; i < size; i++) {
			map.put(i, "v" + i);
		}
		return map;
	}

	@Test
	void onlyMakesWhatIsAskedFor() {
		OnDemandMap<Integer, String, String> map = lazy(5, 1000);
		assertEquals(1005, map.size());
		assertTrue(map.containsKey(900));
		int keys = 0;
		for (Integer ignored : map.keySet()) {
			keys++;
		}
		assertEquals(1005, keys);
		assertEquals(0, this.made.get());
		assertEquals("v7", map.get(7));
		assertEquals("v7", map.get(7));
		assertEquals(1, this.made.get());
	}

	@Test
	void modsCanReplaceModels() {
		OnDemandMap<Integer, String, String> map = lazy(5, 20);
		assertEquals("v3!", map.computeIfPresent(3, (key, v) -> v + "!"));
		assertEquals("v9!", map.computeIfPresent(9, (key, v) -> v + "!"));
		assertNull(map.computeIfPresent(99, (key, v) -> v + "!"));
		assertEquals("v9!", map.put(9, "new"));
		assertEquals("new", map.get(9));
		for (Map.Entry<Integer, String> entry : map.entrySet()) {
			if (entry.getKey() == 12) {
				entry.setValue("twelve");
			}
		}
		assertEquals("twelve", map.get(12));
		map.replaceAll((k, v) -> k + v);
		assertEquals("12twelve", map.get(12));
		assertEquals("4v4", map.get(4));
		assertEquals(25, map.size());
	}

	@Test
	void behavesLikeAnOrdinaryMap() {
		Random random = new Random(42);
		for (int round = 0; round < 200; round++) {
			int ready = random.nextInt(8);
			int pending = random.nextInt(400);
			OnDemandMap<Integer, String, String> map = lazy(ready, pending);
			Map<Integer, String> expected = plain(ready + pending);
			for (int step = 0; step < 60; step++) {
				int key = random.nextInt(ready + pending + 5);
				String value = "s" + step;
				switch (random.nextInt(11)) {
					case 0 -> assertEquals(expected.put(key, value), map.put(key, value));
					case 1 -> assertEquals(expected.remove(key), map.remove(key));
					case 2 -> assertEquals(expected.get(key), map.get(key));
					case 3 -> assertEquals(expected.putIfAbsent(key, value), map.putIfAbsent(key, value));
					case 4 -> assertEquals(expected.computeIfAbsent(key, ignored -> value), map.computeIfAbsent(key, ignored -> value));
					case 5 -> assertEquals(expected.merge(key, value, String::concat), map.merge(key, value, String::concat));
					case 6 -> assertEquals(expected.keySet().remove(key), map.keySet().remove(key));
					case 7 -> assertEquals(expected.compute(key, (result, error) -> null), map.compute(key, (result, error) -> null));
					case 8 -> {
						expected.entrySet().removeIf(e -> e.getKey() % 7 == key % 7);
						map.entrySet().removeIf(e -> e.getKey() % 7 == key % 7);
					}
					case 9 -> assertEquals(expected.containsKey(key), map.containsKey(key));
					default -> assertEquals(expected.getOrDefault(key, "none"), map.getOrDefault(key, "none"));
				}
				assertEquals(expected.size(), map.size());
			}
			assertEquals(expected, map);
			assertEquals(map, expected);
			assertEquals(expected.keySet(), map.keySet());
			assertEquals(expected.values().stream().sorted().toList(), map.values().stream().sorted().toList());
			Iterator<String> values = map.values().iterator();
			while (values.hasNext()) {
				values.next();
				values.remove();
			}
			assertTrue(map.isEmpty());
			assertFalse(map.containsKey(1));
		}
	}
}
