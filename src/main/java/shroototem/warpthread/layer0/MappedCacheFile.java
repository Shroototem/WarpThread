package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

public final class MappedCacheFile implements AutoCloseable {
	private final Path path;
	private final long byteSize;
	private final CacheBytes bytes;
	private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
	private final AtomicBoolean closed = new AtomicBoolean(false);

	private MappedCacheFile(Path path, long byteSize, CacheBytes bytes) {
		this.path = path;
		this.byteSize = byteSize;
		this.bytes = bytes;
	}

	public static MappedCacheFile openReadOnly(Path path) throws IOException {
		Path normalized = path.toAbsolutePath().normalize();
		try (FileChannel channel = FileChannel.open(normalized, StandardOpenOption.READ)) {
			long size = channel.size();
			if (size <= 0L) {
				throw new IOException("Cannot map empty cache file: " + normalized);
			}
			return new MappedCacheFile(normalized, size, CacheBytes.map(channel, size));
		}
	}

	public Path path() {
		return this.path;
	}

	public long byteSize() {
		return this.byteSize;
	}

	public boolean isOpen() {
		return !this.closed.get();
	}

	public byte[] copyBytes(long offset, int length) {
		byte[] out = new byte[length];
		copyInto(offset, out, 0, length);
		return out;
	}

	public void copyInto(long offset, byte[] dst, int dstOff, int length) {
		if (offset < 0L || length < 0 || offset > this.byteSize - length) {
			throw new IndexOutOfBoundsException(
				"Invalid range [offset=" + offset + ", length=" + length + "] for size " + this.byteSize
			);
		}
		if (length == 0) {
			return;
		}
		this.lock.readLock().lock();
		try {
			ensureOpen();
			this.bytes.copy(offset, dst, dstOff, length);
		} finally {
			this.lock.readLock().unlock();
		}
	}

	public <T> T withBytes(Function<CacheBytes, T> reader) {
		this.lock.readLock().lock();
		try {
			ensureOpen();
			return reader.apply(this.bytes);
		} finally {
			this.lock.readLock().unlock();
		}
	}

	private void ensureOpen() {
		if (this.closed.get()) {
			throw new IllegalStateException("Mapped cache file is already closed: " + this.path);
		}
	}

	@Override
	public void close() {
		this.lock.writeLock().lock();
		try {
			if (this.closed.compareAndSet(false, true)) {
				this.bytes.close();
			}
		} finally {
			this.lock.writeLock().unlock();
		}
	}
}
