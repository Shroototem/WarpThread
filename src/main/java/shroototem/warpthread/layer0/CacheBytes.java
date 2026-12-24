package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
//? if >=26.1 {
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
//?} else {
/*import java.lang.reflect.Field;
import java.nio.ByteBuffer;
*///?}

/**
 * The little-endian bytes of a cache file that is mapped into memory. Whoever closes it has to make sure that
 * nobody reads it any more, see {@link MappedCacheFile}.
 */
public final class CacheBytes {
	//? if >=26.1 {
	private static final ValueLayout.OfInt INT = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfFloat FLOAT = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	private final Arena arena;
	private final MemorySegment memory;

	private CacheBytes(Arena arena, MemorySegment memory) {
		this.arena = arena;
		this.memory = memory;
	}

	static CacheBytes map(FileChannel channel, long size) throws IOException {
		Arena arena = Arena.ofShared();
		try {
			return new CacheBytes(arena, channel.map(FileChannel.MapMode.READ_ONLY, 0L, size, arena));
		} catch (Throwable t) {
			arena.close();
			throw t;
		}
	}

	public long byteSize() {
		return this.memory.byteSize();
	}

	public byte getByte(long offset) {
		return this.memory.get(ValueLayout.JAVA_BYTE, offset);
	}

	public int getInt(long offset) {
		return this.memory.get(INT, offset);
	}

	public long getLong(long offset) {
		return this.memory.get(LONG, offset);
	}

	public float getFloat(long offset) {
		return this.memory.get(FLOAT, offset);
	}

	public void copy(long offset, byte[] target, int start, int length) {
		MemorySegment.copy(this.memory, ValueLayout.JAVA_BYTE, offset, target, start, length);
	}

	void close() {
		this.arena.close();
	}
	//?} else {
	/*private final ByteBuffer memory;

	private CacheBytes(ByteBuffer memory) {
		this.memory = memory;
	}

	static CacheBytes map(FileChannel channel, long size) throws IOException {
		if (size > Integer.MAX_VALUE) {
			throw new IOException("Cache file too large to map: " + size);
		}
		return new CacheBytes(channel.map(FileChannel.MapMode.READ_ONLY, 0L, size).order(ByteOrder.LITTLE_ENDIAN));
	}

	private static int position(long offset) {
		if (offset < 0L || offset > Integer.MAX_VALUE) {
			throw new IndexOutOfBoundsException("Invalid offset " + offset);
		}
		return (int) offset;
	}

	public long byteSize() {
		return this.memory.capacity();
	}

	public byte getByte(long offset) {
		return this.memory.get(position(offset));
	}

	public int getInt(long offset) {
		return this.memory.getInt(position(offset));
	}

	public long getLong(long offset) {
		return this.memory.getLong(position(offset));
	}

	public float getFloat(long offset) {
		return this.memory.getFloat(position(offset));
	}

	public void copy(long offset, byte[] target, int start, int length) {
		this.memory.get(position(offset), target, start, length);
	}

	void close() {
		// Without this, the file stays open until the next garbage collection and Windows would not let us replace it.
		try {
			Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
			field.setAccessible(true);
			((sun.misc.Unsafe) field.get(null)).invokeCleaner(this.memory);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
			// The garbage collector closes it.
		}
	}
	*///?}
}
