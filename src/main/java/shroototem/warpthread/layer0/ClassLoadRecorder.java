package shroototem.warpthread.layer0;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.objectweb.asm.Type;

/** Remembers which classes the game loads on its way to the title screen, in order. */
public final class ClassLoadRecorder {
	/** Fewer new classes than this are not worth rewriting the list for. */
	private static final int WORTHWHILE_CHANGE = 200;

	private final Object mixinLock;
	private final Queue<String> loaded = new ConcurrentLinkedQueue<>();
	private final Set<String> loadedByMixin = ConcurrentHashMap.newKeySet();
	private volatile boolean recording = true;

	/**
	 * @param mixinLock the lock Mixin holds while it works
	 */
	ClassLoadRecorder(Object mixinLock) {
		this.mixinLock = mixinLock;
	}

	void onClassLoad(Type type) {
		if (!this.recording) {
			return;
		}
		String name = type.getClassName();
		if (Thread.holdsLock(this.mixinLock)) {
			this.loadedByMixin.add(name);
		} else {
			this.loaded.add(name);
		}
	}

	public void stop() {
		this.recording = false;
	}

	/**
	 * Merges what this start loaded into the list of an earlier one.
	 *
	 * @param gone classes of the earlier list that do not exist any more
	 * @return the new list, or empty if the old one is still good
	 */
	public Optional<List<String>> updatedOrder(Collection<String> previous, Collection<String> gone) {
		Set<String> merged = new LinkedHashSet<>(previous);
		// Mixin waits for these while everybody else may be waiting for Mixin. Loading them on another thread
		// at the same time could make the two wait for each other.
		boolean unsafe = merged.removeAll(this.loadedByMixin);
		boolean shorter = merged.removeAll(gone);
		int before = merged.size();
		for (String name : this.loaded) {
			if (!this.loadedByMixin.contains(name)) {
				merged.add(name);
			}
		}
		int added = merged.size() - before;
		if (!unsafe && !shorter && (added == 0 || !previous.isEmpty() && added < WORTHWHILE_CHANGE)) {
			return Optional.empty();
		}
		return Optional.of(new ArrayList<>(merged));
	}
}
