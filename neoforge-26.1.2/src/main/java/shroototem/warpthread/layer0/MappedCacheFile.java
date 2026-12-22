package shroototem.warpthread.layer0;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

public final class MappedCacheFile implements AutoCloseable {
	private final Path path;
	private final long byteSize;
	private final Arena arena;
	private final MemorySegment segment;
	private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
	private final AtomicBoolean closed = new AtomicBoolean(false);

	private MappedCacheFile(Path path, long byteSize, Arena arena, MemorySegment segment) {
		this.path = path;
		this.byteSize = byteSize;
		this.arena = arena;
		this.segment = segment;
	}

	public static MappedCacheFile openReadOnly(Path path) throws IOException {
		Path normalized = path.toAbsolutePath().normalize();
		try (FileChannel channel = FileChannel.open(normalized, StandardOpenOption.READ)) {
			long size = channel.size();
			if (size <= 0L) {
				throw new IOException("Cannot map empty cache file: " + normalized);
			}
			Arena arena = Arena.ofShared();
			try {
				MemorySegment segment = channel.map(FileChannel.MapMode.READ_ONLY, 0L, size, arena);
				return new MappedCacheFile(normalized, size, arena, segment);
			} catch (Throwable t) {
				try {
					arena.close();
				} catch (Throwable suppressed) {
					t.addSuppressed(suppressed);
				}
				if (t instanceof IOException io) {
					throw io;
				}
				throw new IOException("Failed to map cache file: " + normalized, t);
			}
		}
	}

	public Path path() {
		return this.path;
	}

	public long byteSize() {
		return this.byteSize;
	}

	public boolean isOpen() {
		return !this.closed.get() && this.arena.scope().isAlive();
	}

	public byte[] copyBytes(long offset, int length) {
		if (offset < 0L || length < 0 || offset > this.byteSize - length) {
			throw new IndexOutOfBoundsException(
				"Invalid range [offset=" + offset + ", length=" + length + "] for size " + this.byteSize
			);
		}
		this.lock.readLock().lock();
		try {
			ensureOpen();
			byte[] out = new byte[length];
			if (length > 0) {
				MemorySegment.copy(this.segment, ValueLayout.JAVA_BYTE, offset, out, 0, length);
			}
			return out;
		} finally {
			this.lock.readLock().unlock();
		}
	}

	public <T> T withSegment(Function<MemorySegment, T> reader) {
		this.lock.readLock().lock();
		try {
			ensureOpen();
			return reader.apply(this.segment);
		} finally {
			this.lock.readLock().unlock();
		}
	}

	private void ensureOpen() {
		if (this.closed.get() || !this.arena.scope().isAlive()) {
			throw new IllegalStateException("Mapped cache file is already closed: " + this.path);
		}
	}

	@Override
	public void close() {
		this.lock.writeLock().lock();
		try {
			if (this.closed.compareAndSet(false, true)) {
				if (this.arena.scope().isAlive()) {
					this.arena.close();
				}
			}
		} finally {
			this.lock.writeLock().unlock();
		}
	}
}
