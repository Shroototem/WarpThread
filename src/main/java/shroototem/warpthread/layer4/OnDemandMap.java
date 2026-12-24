package shroototem.warpthread.layer4;

import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import shroototem.warpthread.layer0.GameLoader;

/**
 * A map whose values are made the first time somebody asks for them. For everybody else it behaves like the
 * ordinary changeable map it stands in for: mods may read, replace, add and remove entries.
 *
 * @param <K> key, compared by {@code equals}
 * @param <U> what a value is made from
 * @param <V> value
 */
public abstract class OnDemandMap<K, U, V> extends AbstractMap<K, V> {
	/** Once one walk over the entries has asked for this many values, the rest are made on all cores. */
	private static final int MAKE_ALL_AFTER = 256;

	private final Map<K, V> ready;
	private final Map<K, U> pending;
	/** Values made so far and values other mods put in. Wins over {@link #ready} and {@link #pending}. */
	private final ConcurrentHashMap<K, V> made = new ConcurrentHashMap<>();
	/** Keys in neither {@link #ready} nor {@link #pending} that were put in later. */
	private final Set<K> added = ConcurrentHashMap.newKeySet();
	/** Keys of {@link #ready} and {@link #pending} that were taken out. */
	private final Set<K> removed = ConcurrentHashMap.newKeySet();
	private volatile boolean anyRemoved;

	/** Neither map may be changed afterwards, and they must not share keys. */
	protected OnDemandMap(Map<K, V> ready, Map<K, U> pending) {
		this.ready = ready;
		this.pending = pending;
	}

	/** Makes the value for a key. {@code null} means there is none yet; it is asked for again next time. */
	protected abstract V make(K key, U source);

	private boolean isOriginal(Object key) {
		return this.ready.containsKey(key) || this.pending.containsKey(key);
	}

	private boolean isRemoved(Object key) {
		return this.anyRemoved && this.removed.contains(key);
	}

	@Override
	public V get(Object key) {
		if (key == null) {
			return null;
		}
		V value = this.made.get(key);
		if (value != null) {
			return value;
		}
		if (isRemoved(key)) {
			return null;
		}
		value = this.ready.get(key);
		if (value != null) {
			return value;
		}
		U source = this.pending.get(key);
		if (source == null) {
			return null;
		}
		@SuppressWarnings("unchecked")
		K typed = (K) key;
		return this.made.computeIfAbsent(typed, k -> make(k, source));
	}

	@Override
	public V getOrDefault(Object key, V defaultValue) {
		V value = get(key);
		return value != null ? value : defaultValue;
	}

	@Override
	public boolean containsKey(Object key) {
		return key != null && (this.added.contains(key) || isOriginal(key) && !isRemoved(key));
	}

	@Override
	public int size() {
		return this.ready.size() + this.pending.size() + this.added.size() - this.removed.size();
	}

	@Override
	public boolean isEmpty() {
		return size() == 0;
	}

	/** Putting {@code null} takes the key out, which reads the same to everybody who asks for it. */
	@Override
	public V put(K key, V value) {
		Objects.requireNonNull(key);
		if (value == null) {
			return remove(key);
		}
		V previous = get(key);
		this.made.put(key, value);
		if (isOriginal(key)) {
			this.removed.remove(key);
		} else {
			this.added.add(key);
		}
		return previous;
	}

	@Override
	public V remove(Object key) {
		if (!containsKey(key)) {
			return null;
		}
		V previous = get(key);
		drop(key);
		return previous;
	}

	/** Like {@link #remove}, without making the old value first. */
	@SuppressWarnings("unchecked")
	private void drop(Object key) {
		if (!this.added.remove(key)) {
			this.removed.add((K) key);
			this.anyRemoved = true;
		}
		this.made.remove(key);
	}

	@Override
	public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
		makeAll();
		super.replaceAll(function);
	}

	/** Makes everything that is still missing, on all cores, as the game would have done. */
	private void makeAll() {
		this.pending.keySet().parallelStream().forEach(GameLoader.each(this::get));
	}

	private List<K> keys() {
		List<K> keys = new ArrayList<>(size());
		for (K key : this.ready.keySet()) {
			if (!isRemoved(key)) {
				keys.add(key);
			}
		}
		for (K key : this.pending.keySet()) {
			if (!isRemoved(key)) {
				keys.add(key);
			}
		}
		keys.addAll(this.added);
		return keys;
	}

	@Override
	public Set<K> keySet() {
		return new AbstractSet<>() {
			@Override
			public Iterator<K> iterator() {
				return new KeyWalk();
			}

			@Override
			public int size() {
				return OnDemandMap.this.size();
			}

			@Override
			public boolean contains(Object key) {
				return containsKey(key);
			}

			@Override
			public boolean remove(Object key) {
				if (!containsKey(key)) {
					return false;
				}
				drop(key);
				return true;
			}
		};
	}

	@Override
	public Collection<V> values() {
		return new AbstractCollection<>() {
			@Override
			public Iterator<V> iterator() {
				makeAll();
				Iterator<Entry<K, V>> entries = entrySet().iterator();
				return new Iterator<>() {
					@Override
					public boolean hasNext() {
						return entries.hasNext();
					}

					@Override
					public V next() {
						return entries.next().getValue();
					}

					@Override
					public void remove() {
						entries.remove();
					}
				};
			}

			@Override
			public int size() {
				return OnDemandMap.this.size();
			}
		};
	}

	@Override
	public Set<Entry<K, V>> entrySet() {
		return new AbstractSet<>() {
			@Override
			public Iterator<Entry<K, V>> iterator() {
				KeyWalk keys = new KeyWalk();
				int[] asked = new int[1];
				return new Iterator<>() {
					@Override
					public boolean hasNext() {
						return keys.hasNext();
					}

					@Override
					public Entry<K, V> next() {
						return new LiveEntry(keys.next(), asked);
					}

					@Override
					public void remove() {
						keys.remove();
					}
				};
			}

			@Override
			public int size() {
				return OnDemandMap.this.size();
			}
		};
	}

	/** Walks over a copy of the keys, so changing the map on the way is fine. */
	private final class KeyWalk implements Iterator<K> {
		private final Iterator<K> keys = keys().iterator();
		private K last;

		@Override
		public boolean hasNext() {
			return this.keys.hasNext();
		}

		@Override
		public K next() {
			this.last = this.keys.next();
			return this.last;
		}

		@Override
		public void remove() {
			if (this.last == null) {
				throw new IllegalStateException();
			}
			drop(this.last);
			this.last = null;
		}
	}

	/** An entry that makes its value only when asked, and writes changes through to the map. */
	private final class LiveEntry implements Entry<K, V> {
		private final K key;
		private final int[] asked;

		LiveEntry(K key, int[] asked) {
			this.key = key;
			this.asked = asked;
		}

		@Override
		public K getKey() {
			return this.key;
		}

		@Override
		public V getValue() {
			if (++this.asked[0] == MAKE_ALL_AFTER) {
				makeAll();
			}
			return get(this.key);
		}

		@Override
		public V setValue(V value) {
			return put(this.key, value);
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof Entry<?, ?> entry
				&& this.key.equals(entry.getKey()) && Objects.equals(getValue(), entry.getValue());
		}

		@Override
		public int hashCode() {
			return this.key.hashCode() ^ Objects.hashCode(getValue());
		}

		@Override
		public String toString() {
			return this.key + "=" + getValue();
		}
	}
}
