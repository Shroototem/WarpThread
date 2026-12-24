package shroototem.warpthread.layer0;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Something that is opened once, on its own thread, while the game goes on without it. Until it is ready,
 * {@link #get()} gives {@code null}. If it is closed first, whatever is still being opened is closed as well.
 */
public final class BackgroundResource<T extends AutoCloseable> {
	private final CompletableFuture<Void> finished = new CompletableFuture<>();
	private volatile T value;
	private boolean started;
	private boolean closed;

	/** Opens it with {@code opener}, which gives {@code null} if that is not possible. Only the first call counts. */
	public void open(String threadName, boolean inBackground, Supplier<T> opener) {
		synchronized (this) {
			if (this.started || this.closed) {
				return;
			}
			this.started = true;
		}
		Runnable task = () -> {
			try {
				publish(opener.get());
			} finally {
				this.finished.complete(null);
			}
		};
		if (!inBackground) {
			task.run();
			return;
		}
		Thread worker = new Thread(task, threadName);
		worker.setDaemon(true);
		worker.setContextClassLoader(BackgroundResource.class.getClassLoader());
		try {
			worker.start();
		} catch (OutOfMemoryError e) {
			// No thread to be had, so do it here.
			task.run();
		}
	}

	private void publish(T opened) {
		synchronized (this) {
			if (!this.closed) {
				this.value = opened;
				return;
			}
		}
		closeQuietly(opened);
	}

	/** What was opened, or {@code null} if it is not ready, could not be opened or is closed. */
	public T get() {
		return this.value;
	}

	/** Waits until opening is over, then gives the same as {@link #get()}. Returns at once if it never started. */
	public T await() {
		if (isOpening()) {
			this.finished.join();
		}
		return this.value;
	}

	/** Runs {@code action} with the opened resource: now if it is ready, otherwise as soon as it is. */
	public void whenReady(Consumer<T> action) {
		this.finished.thenRun(() -> {
			T ready = this.value;
			if (ready != null) {
				action.accept(ready);
			}
		});
	}

	/** Closes it. Waits a moment for opening to finish, so that nothing is pulled away from under it. */
	public void close(long waitMillis) {
		T toClose;
		synchronized (this) {
			this.closed = true;
			toClose = this.value;
			this.value = null;
		}
		closeQuietly(toClose);
		if (isOpening()) {
			try {
				this.finished.get(waitMillis, TimeUnit.MILLISECONDS);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			} catch (ExecutionException | TimeoutException ignored) {
				// It closes itself once it is done.
			}
		}
	}

	private synchronized boolean isOpening() {
		return this.started && !this.finished.isDone();
	}

	private static void closeQuietly(AutoCloseable resource) {
		if (resource == null) {
			return;
		}
		try {
			resource.close();
		} catch (Exception ignored) {
			// Nobody uses it any more.
		}
	}
}
