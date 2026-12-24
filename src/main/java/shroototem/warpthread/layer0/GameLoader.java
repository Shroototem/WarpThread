package shroototem.warpthread.layer0;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * For work with game classes that runs on Java's shared threads. Those do not know the game's class loader, and
 * Mixin asks the thread for it: a class that is loaded there for the first time and that a mod changes would fail.
 */
public final class GameLoader {
	private static final ClassLoader LOADER = GameLoader.class.getClassLoader();

	private GameLoader() {
	}

	public static <T> Supplier<T> supply(Supplier<T> work) {
		return () -> {
			Thread thread = Thread.currentThread();
			ClassLoader before = enter(thread);
			try {
				return work.get();
			} finally {
				thread.setContextClassLoader(before);
			}
		};
	}

	public static <T, R> Function<T, R> map(Function<T, R> work) {
		return value -> {
			Thread thread = Thread.currentThread();
			ClassLoader before = enter(thread);
			try {
				return work.apply(value);
			} finally {
				thread.setContextClassLoader(before);
			}
		};
	}

	public static <T> Consumer<T> each(Consumer<T> work) {
		return value -> {
			Thread thread = Thread.currentThread();
			ClassLoader before = enter(thread);
			try {
				work.accept(value);
			} finally {
				thread.setContextClassLoader(before);
			}
		};
	}

	public static IntConsumer eachIndex(IntConsumer work) {
		return index -> {
			Thread thread = Thread.currentThread();
			ClassLoader before = enter(thread);
			try {
				work.accept(index);
			} finally {
				thread.setContextClassLoader(before);
			}
		};
	}

	private static ClassLoader enter(Thread thread) {
		ClassLoader before = thread.getContextClassLoader();
		thread.setContextClassLoader(LOADER);
		return before;
	}
}
