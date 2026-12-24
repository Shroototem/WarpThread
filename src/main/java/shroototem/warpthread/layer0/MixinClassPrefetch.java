package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.service.IClassBytecodeProvider;

/**
 * Parses the classes that Mixin is about to read on several threads. While Mixin prepares the configs of all
 * mods, it reads every class they target one after another, and nearly always the same ones as last time.
 *
 * <p>The list of an earlier start only says what to parse. The classes themselves always come from the files
 * of this start, through the same provider Mixin would use, so an outdated list can cost time but cannot
 * change anything. Every parsed class is handed out once, because Mixin may change what it gets.
 *
 * <p>Mixin never waits for a helper thread: what is not ready yet, it reads itself.
 */
final class MixinClassPrefetch implements IClassBytecodeProvider {
	static final String FILE = ArenaCacheManager.MIXIN_CLASSES_FILE;
	private static final int MAX_CLASSES = 20_000;
	private static final int MAX_WORKERS = 8;

	private final IClassBytecodeProvider delegate;
	private final Map<String, Slot> slots = new ConcurrentHashMap<>();
	private final Queue<String> requested = new ConcurrentLinkedQueue<>();
	private final AtomicInteger handedOut = new AtomicInteger();
	private volatile boolean active = true;

	MixinClassPrefetch(IClassBytecodeProvider delegate) {
		this.delegate = delegate;
	}

	/** @param previous what {@link #requested()} returned in an earlier start */
	void start(List<String> previous, int cpus) {
		List<Slot> order = new ArrayList<>(previous.size());
		for (String key : previous) {
			Slot slot = Slot.parse(key);
			if (slot != null && this.slots.putIfAbsent(key, slot) == null) {
				order.add(slot);
			}
		}
		if (order.isEmpty()) {
			return;
		}
		AtomicInteger cursor = new AtomicInteger();
		ClassLoader context = Thread.currentThread().getContextClassLoader();
		for (int i = 0; i < Clamp.of(cpus / 2, 1, MAX_WORKERS); i++) {
			Thread worker = new Thread(() -> parseAll(order, cursor), "WarpThread-MixinPrefetch-" + (i + 1));
			worker.setDaemon(true);
			worker.setContextClassLoader(context);
			worker.start();
		}
	}

	private void parseAll(List<Slot> order, AtomicInteger cursor) {
		for (int i = cursor.getAndIncrement(); i < order.size() && this.active; i = cursor.getAndIncrement()) {
			Slot slot = order.get(i);
			if (!slot.state.compareAndSet(Slot.OPEN, Slot.PARSING)) {
				continue;
			}
			try {
				slot.node = readClass(slot.name, slot.flags);
				if (!slot.state.compareAndSet(Slot.PARSING, Slot.READY)) {
					slot.node = null;
				}
			} catch (ClassNotFoundException | IOException | RuntimeException | LinkageError ignored) {
				// Mixin gets the same error when it asks for the class itself.
				slot.state.set(Slot.TAKEN);
			}
		}
	}

	/** Forgets what nobody asked for. Later requests are passed on. */
	void stop() {
		this.active = false;
		this.slots.clear();
	}

	List<String> requested() {
		Set<String> unique = new LinkedHashSet<>(this.requested);
		return unique.stream().limit(MAX_CLASSES).toList();
	}

	int handedOut() {
		return this.handedOut.get();
	}

	@Override
	public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException {
		return this.delegate.getClassNode(name);
	}

	private ClassNode readClass(String name, int readerFlags) throws ClassNotFoundException, IOException {
		//? if !oldmixin {
		return this.delegate.getClassNode(name, true, readerFlags);
		//?} else
		//return this.delegate.getClassNode(name, true);
	}

	//? if !oldmixin {
	@Override
	public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException, IOException {
		return this.delegate.getClassNode(name, runTransformers);
	}

	@Override
	public ClassNode getClassNode(String name, boolean runTransformers, int readerFlags) throws ClassNotFoundException, IOException {
		return this.active && runTransformers
			? handOut(name, readerFlags)
			: this.delegate.getClassNode(name, runTransformers, readerFlags);
	}
	//?} else {
	/*@Override
	public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException, IOException {
		return this.active && runTransformers ? handOut(name, 0) : this.delegate.getClassNode(name, runTransformers);
	}
	*///?}

	private ClassNode handOut(String name, int readerFlags) throws ClassNotFoundException, IOException {
		String key = Slot.key(name, readerFlags);
		Slot slot = this.slots.get(key);
		if (slot != null && slot.state.getAndSet(Slot.TAKEN) == Slot.READY) {
			ClassNode node = slot.node;
			slot.node = null;
			this.handedOut.incrementAndGet();
			this.requested.add(key);
			return node;
		}
		ClassNode node = readClass(name, readerFlags);
		// Only what was found: looking for a missing class can make Mixin generate one.
		this.requested.add(key);
		return node;
	}

	static List<String> read(Path file) {
		try {
			return Files.isRegularFile(file) ? Files.readAllLines(file) : List.of();
		} catch (IOException | RuntimeException ignored) {
			return List.of();
		}
	}

	static void write(Path file, List<String> keys) throws IOException {
		AtomicFileIO.writeStringAtomically(file, String.join("\n", keys));
	}

	private static final class Slot {
		static final int OPEN = 0;
		static final int PARSING = 1;
		static final int READY = 2;
		static final int TAKEN = 3;

		final String name;
		final int flags;
		final AtomicInteger state = new AtomicInteger(OPEN);
		volatile ClassNode node;

		private Slot(String name, int flags) {
			this.name = name;
			this.flags = flags;
		}

		static String key(String name, int flags) {
			return flags + " " + name.replace('.', '/');
		}

		static Slot parse(String key) {
			int space = key.indexOf(' ');
			if (space <= 0 || space == key.length() - 1 || key.startsWith("org/spongepowered/asm/synthetic/", space + 1)) {
				return null;
			}
			try {
				return new Slot(key.substring(space + 1), Integer.parseInt(key, 0, space, 10));
			} catch (NumberFormatException ignored) {
				return null;
			}
		}
	}
}
