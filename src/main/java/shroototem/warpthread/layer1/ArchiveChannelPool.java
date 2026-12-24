package shroototem.warpthread.layer1;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ArchiveChannelPool implements AutoCloseable {
	private final int maxOpenChannels;
	private final LinkedHashMap<Path, PooledChannel> cache;
	private boolean closed = false;

	public ArchiveChannelPool(int maxOpenChannels) {
		this.maxOpenChannels = Math.max(1, maxOpenChannels);
		this.cache = new LinkedHashMap<>(Math.min(64, this.maxOpenChannels), 0.75f, true);
	}

	public Lease acquire(Path path) throws IOException {
		Path normalized = path.toAbsolutePath().normalize();
		PooledChannel existing;
		synchronized (this) {
			if (this.closed) {
				throw new IOException("ArchiveChannelPool is closed");
			}
			existing = this.cache.get(normalized);
			if (existing != null && !existing.evicted && existing.channel.isOpen()) {
				existing.refCount++;
				return new Lease(this, existing);
			}
			if (existing != null) {
				this.cache.remove(normalized);
			}
		}

		FileChannel opened = FileChannel.open(normalized, StandardOpenOption.READ);
		PooledChannel created = new PooledChannel(normalized, opened);
		List<PooledChannel> toClose = null;
		boolean returnExisting = false;
		synchronized (this) {
			if (this.closed) {
				try {
					opened.close();
				} catch (IOException ignored) {
					// Ignore close error on shutdown.
				}
				throw new IOException("ArchiveChannelPool is closed");
			}
			PooledChannel race = this.cache.get(normalized);
			if (race != null && !race.evicted && race.channel.isOpen()) {
				race.refCount++;
				existing = race;
				returnExisting = true;
			} else {
				created.refCount = 1;
				this.cache.put(normalized, created);
				toClose = evictExcessLocked();
			}
		}
		if (returnExisting) {
			try {
				opened.close();
			} catch (IOException ignored) {
				// Ignore close error for unused duplicate open.
			}
			return new Lease(this, existing);
		}
		closeChannelsQuietly(toClose);
		return new Lease(this, created);
	}

	public void invalidate(Path path) {
		Path normalized = path.toAbsolutePath().normalize();
		PooledChannel removed = null;
		synchronized (this) {
			PooledChannel pc = this.cache.remove(normalized);
			if (pc != null) {
				pc.evicted = true;
				if (pc.refCount == 0) {
					removed = pc;
				}
			}
		}
		if (removed != null) {
			closeQuietly(removed.channel);
		}
	}

	@Override
	public void close() {
		List<PooledChannel> toClose;
		synchronized (this) {
			this.closed = true;
			toClose = new ArrayList<>(this.cache.size());
			for (PooledChannel pc : this.cache.values()) {
				pc.evicted = true;
				if (pc.refCount == 0) {
					toClose.add(pc);
				}
			}
			this.cache.clear();
		}
		closeChannelsQuietly(toClose);
	}

	private void release(PooledChannel pooled) {
		boolean shouldClose = false;
		synchronized (this) {
			pooled.refCount--;
			if (pooled.refCount <= 0 && pooled.evicted) {
				shouldClose = true;
			}
		}
		if (shouldClose) {
			closeQuietly(pooled.channel);
		}
	}

	private List<PooledChannel> evictExcessLocked() {
		if (this.cache.size() <= this.maxOpenChannels) {
			return null;
		}
		List<PooledChannel> toClose = new ArrayList<>();
		Iterator<Map.Entry<Path, PooledChannel>> it = this.cache.entrySet().iterator();
		while (this.cache.size() > this.maxOpenChannels && it.hasNext()) {
			PooledChannel candidate = it.next().getValue();
			if (candidate.refCount == 0) {
				candidate.evicted = true;
				it.remove();
				toClose.add(candidate);
			}
		}
		return toClose;
	}

	private static void closeChannelsQuietly(List<PooledChannel> list) {
		if (list == null) {
			return;
		}
		for (PooledChannel pc : list) {
			closeQuietly(pc.channel);
		}
	}

	private static void closeQuietly(FileChannel channel) {
		try {
			channel.close();
		} catch (IOException ignored) {
			// Best-effort close.
		}
	}

	private static final class PooledChannel {
		final Path path;
		final FileChannel channel;
		int refCount = 0;
		boolean evicted = false;

		PooledChannel(Path path, FileChannel channel) {
			this.path = path;
			this.channel = channel;
		}
	}

	public static final class Lease implements AutoCloseable {
		private final ArchiveChannelPool pool;
		private final PooledChannel pooled;
		private final AtomicBoolean released = new AtomicBoolean(false);

		Lease(ArchiveChannelPool pool, PooledChannel pooled) {
			this.pool = pool;
			this.pooled = pooled;
		}

		public FileChannel channel() {
			return this.pooled.channel;
		}

		@Override
		public void close() {
			if (this.released.compareAndSet(false, true)) {
				this.pool.release(this.pooled);
			}
		}
	}
}
