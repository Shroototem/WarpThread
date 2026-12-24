package shroototem.warpthread.layer4;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Every block builds the list of all combinations of its property values. Many blocks have the same
 * properties, so the combinations are kept while blocks are being created and used again.
 */
public final class StateValueRows {
	private static final int MAX_ROWS_PER_TABLE = 8_192;
	private static final int MAX_ROWS = 300_000;
	private static final ConcurrentHashMap<Key, List<?>> TABLES = new ConcurrentHashMap<>();
	private static final AtomicInteger ROWS = new AtomicInteger();
	private static final LongAdder REUSED = new LongAdder();
	private static volatile boolean closed;

	/** The value lists themselves, not what they contain. They never change, which {@link #isFixed} makes sure of. */
	private static final class Key {
		private final Object[] lists;
		private final int hash;

		private Key(Object[] lists) {
			this.lists = lists;
			int h = 1;
			for (Object list : lists) {
				h = 31 * h + System.identityHashCode(list);
			}
			this.hash = h;
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof Key key) || key.lists.length != this.lists.length) {
				return false;
			}
			for (int i = 0; i < this.lists.length; i++) {
				if (this.lists[i] != key.lists[i]) {
					return false;
				}
			}
			return true;
		}
	}

	private StateValueRows() {
	}

	/** The same rows in the same order as {@link Lists#cartesianProduct(List)}. */
	@SuppressWarnings("unchecked")
	public static <B> List<List<B>> product(List<? extends List<? extends B>> values) {
		if (closed) {
			return Lists.cartesianProduct(values);
		}
		for (List<? extends B> list : values) {
			if (!isFixed(list)) {
				return Lists.cartesianProduct(values);
			}
		}
		Key key = new Key(values.toArray());
		List<?> known = TABLES.get(key);
		if (known != null) {
			REUSED.increment();
			return (List<List<B>>) known;
		}
		List<List<B>> product = Lists.cartesianProduct(values);
		int size = product.size();
		if (size > MAX_ROWS_PER_TABLE || ROWS.get() + size > MAX_ROWS) {
			return product;
		}
		List<B>[] rows = new List[size];
		int i = 0;
		for (List<B> row : product) {
			rows[i++] = List.copyOf(row);
		}
		List<List<B>> table = List.of(rows);
		if (TABLES.putIfAbsent(key, table) == null) {
			ROWS.addAndGet(size);
		}
		return table;
	}

	private static boolean isFixed(List<?> list) {
		return list instanceof ImmutableList || list instanceof IntImmutableList || List.copyOf(list) == list;
	}

	public static long reused() {
		return REUSED.sum();
	}

	public static int tables() {
		return TABLES.size();
	}

	/** Frees the memory once all blocks exist. Later calls get the game's own list. */
	public static void close() {
		closed = true;
		TABLES.clear();
	}
}
