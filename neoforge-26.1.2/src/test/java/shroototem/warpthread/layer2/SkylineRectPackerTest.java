package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

final class SkylineRectPackerTest {
	@Test
	void emptyInputReturnsZeroSizedResult() {
		SkylineRectPacker.PackResult result = SkylineRectPacker.pack(List.of(), 1024, 1024);
		assertNotNull(result);
		assertEquals(0, result.width());
		assertEquals(0, result.height());
		assertEquals(0, result.x().length);
		assertEquals(0, result.y().length);
	}

	@Test
	void singleItemUsesPowerOfTwoDimensions() {
		List<SkylineRectPacker.Item<String>> items = List.of(new SkylineRectPacker.Item<>("a", 18, 30));
		SkylineRectPacker.PackResult result = SkylineRectPacker.pack(items, 1024, 1024);
		assertNotNull(result);
		assertEquals(32, result.width());
		assertEquals(32, result.height());
		assertEquals(0, result.x()[0]);
		assertEquals(0, result.y()[0]);
	}

	@Test
	void oversizedItemReturnsNull() {
		List<SkylineRectPacker.Item<String>> items = List.of(new SkylineRectPacker.Item<>("too_big", 2048, 16));
		assertNull(SkylineRectPacker.pack(items, 1024, 1024));
	}

	@Test
	void mipAlignedItemsStayAlignedAndNonOverlapping() {
		int mip = 4;
		int align = 1 << mip; // 16
		List<SkylineRectPacker.Item<Integer>> items = new ArrayList<>();
		Random rng = new Random(42L);
		for (int i = 0; i < 400; i++) {
			int w = (1 + rng.nextInt(8)) * align;
			int h = (1 + rng.nextInt(8)) * align;
			items.add(new SkylineRectPacker.Item<>(i, w, h));
		}
		items.sort(
			Comparator.<SkylineRectPacker.Item<Integer>>comparingInt(it -> -it.height())
				.thenComparingInt(it -> -it.width())
				.thenComparingInt(SkylineRectPacker.Item::entry)
		);

		SkylineRectPacker.PackResult result = SkylineRectPacker.pack(items, 4096, 4096);
		assertNotNull(result);
		assertTrue(isPowerOfTwo(result.width()));
		assertTrue(isPowerOfTwo(result.height()));
		for (int i = 0; i < items.size(); i++) {
			assertEquals(0, result.x()[i] % align, "x must be mip-aligned");
			assertEquals(0, result.y()[i] % align, "y must be mip-aligned");
		}
		assertNoOverlapsGrid(items, result);
	}

	@Test
	void stressTest35kSpritesFits16kBy8kFastWithZeroOverlaps() {
		int count = 35_000;
		List<SkylineRectPacker.Item<Integer>> items = new ArrayList<>(count);
		Random rng = new Random(1337L);
		for (int i = 0; i < count; i++) {
			int roll = rng.nextInt(100);
			int w;
			int h;
			if (roll < 72) {
				w = 18;
				h = 18;
			} else if (roll < 86) {
				w = 34;
				h = 34;
			} else if (roll < 94) {
				w = 66;
				h = 66;
			} else if (roll < 98) {
				w = 18;
				h = 290;
			} else {
				w = 130;
				h = 130;
			}
			items.add(new SkylineRectPacker.Item<>(i, w, h));
		}
		items.sort(
			Comparator.<SkylineRectPacker.Item<Integer>>comparingInt(it -> -it.height())
				.thenComparingInt(it -> -it.width())
				.thenComparingInt(SkylineRectPacker.Item::entry)
		);

		long t0 = System.nanoTime();
		SkylineRectPacker.PackResult result = SkylineRectPacker.pack(items, 16_384, 8_192);
		double elapsedMs = (System.nanoTime() - t0) / 1_000_000.0;

		assertNotNull(result, "35,000 realistic sprites must fit in 16384x8192");
		assertTrue(result.width() <= 16_384 && result.height() <= 8_192);
		assertTrue(isPowerOfTwo(result.width()) && isPowerOfTwo(result.height()));
		assertTrue(elapsedMs < 500.0, "Expected pack < 500 ms, got " + elapsedMs + " ms");
		assertNoOverlapsGrid(items, result);
	}

	private static boolean isPowerOfTwo(int v) {
		return v > 0 && (v & (v - 1)) == 0;
	}

	private static <T> void assertNoOverlapsGrid(
		List<SkylineRectPacker.Item<T>> items,
		SkylineRectPacker.PackResult result
	) {
		int cellSize = 64;
		int gridW = (result.width() + cellSize - 1) / cellSize;
		int gridH = (result.height() + cellSize - 1) / cellSize;
		@SuppressWarnings("unchecked")
		List<Integer>[] buckets = new List[gridW * gridH];
		int[] xs = result.x();
		int[] ys = result.y();

		for (int i = 0; i < items.size(); i++) {
			int x0 = xs[i];
			int y0 = ys[i];
			int x1 = x0 + items.get(i).width();
			int y1 = y0 + items.get(i).height();
			assertTrue(x0 >= 0 && y0 >= 0 && x1 <= result.width() && y1 <= result.height(),
				"Item " + i + " out of bounds: [" + x0 + "," + y0 + "," + x1 + "," + y1 + "]");

			int gx0 = x0 / cellSize;
			int gx1 = (x1 - 1) / cellSize;
			int gy0 = y0 / cellSize;
			int gy1 = (y1 - 1) / cellSize;
			for (int gy = gy0; gy <= gy1; gy++) {
				for (int gx = gx0; gx <= gx1; gx++) {
					int cell = gy * gridW + gx;
					List<Integer> list = buckets[cell];
					if (list == null) {
						list = new ArrayList<>(4);
						buckets[cell] = list;
					} else {
						for (int prev : list) {
							int px0 = xs[prev];
							int py0 = ys[prev];
							int px1 = px0 + items.get(prev).width();
							int py1 = py0 + items.get(prev).height();
							boolean overlaps = x0 < px1 && x1 > px0 && y0 < py1 && y1 > py0;
							if (overlaps) {
								throw new AssertionError("Items " + prev + " and " + i + " overlap!");
							}
						}
					}
					list.add(i);
				}
			}
		}
	}
}
