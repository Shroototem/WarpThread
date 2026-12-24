package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Has the mods built with the longest chain of dependent work first. How long each mod takes is remembered from
 * one start to the next by its id. A mod that was not there before is judged by the number of its classes.
 */
public final class ModBuildOrder {
	public static final String FILE = ArenaCacheManager.MOD_TIMES_FILE;
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_CPUS = 4;
	/** Java makes new classes one after the other in places, so more mods at once only wait for each other. */
	private static final int MAX_WORKERS = 8;
	private static final long BASE_NANOS = 1_000_000L;
	private static final long NANOS_PER_CLASS = 100_000L;

	/**
	 * The mods in the order in which the loader goes through them.
	 *
	 * @param ids          the id of each mod, or an empty text for a step of the loader itself
	 * @param predecessors which mods each one waits for
	 * @param classes      how many classes each mod has
	 */
	public record Mods(List<String> ids, int[][] predecessors, int[] classes) {
	}

	private final Path file;
	private final Supplier<Mods> source;
	private final LongestChainFirst executor;
	private List<String> ids = List.of();

	private ModBuildOrder(Path file, Executor workers, Supplier<Mods> source) {
		this.file = file;
		this.source = source;
		this.executor = new LongestChainFirst(workers, Math.min(MAX_WORKERS, Runtime.getRuntime().availableProcessors()), this::plan);
	}

	/** @return null if the computer has too few processors for the order to matter */
	public static ModBuildOrder create(Path file, Executor workers, Supplier<Mods> source) {
		return Runtime.getRuntime().availableProcessors() < MIN_CPUS ? null : new ModBuildOrder(file, workers, source);
	}

	/** Begins with the mods that wait for nothing. The loader must have handed over all mods. */
	public void start() {
		this.executor.start();
	}

	/** To be used in place of the loader's own workers. */
	public Executor executor() {
		return this.executor;
	}

	/**
	 * Wraps what the loader calls again and again while it waits. It does so right after it has handed over all
	 * mods, which is the moment to begin.
	 */
	public Runnable startingWith(Runnable periodicTask) {
		return () -> {
			this.executor.start();
			periodicTask.run();
		};
	}

	private LongestChainFirst.Plan plan() {
		Mods mods = this.source.get();
		Map<String, Long> known = read(this.file);
		long[] costs = new long[mods.ids().size()];
		for (int i = 0; i < costs.length; i++) {
			Long time = known.get(mods.ids().get(i));
			costs[i] = time != null ? time : BASE_NANOS + NANOS_PER_CLASS * mods.classes()[i];
		}
		this.ids = mods.ids();
		return new LongestChainFirst.Plan(mods.predecessors(), costs);
	}

	/** Remembers how long the mods took. Must be called after all of them are built. */
	public void save() {
		long[] nanos = this.executor.measured();
		if (nanos.length == 0 || nanos.length != this.ids.size()) {
			return;
		}
		Map<String, Long> times = new TreeMap<>();
		for (int i = 0; i < nanos.length; i++) {
			if (nanos[i] > 0L && !this.ids.get(i).isEmpty()) {
				times.put(this.ids.get(i), nanos[i]);
			}
		}
		Thread writer = new Thread(() -> {
			try {
				write(this.file, times);
			} catch (IOException e) {
				LOGGER.warn("[WarpThread] Could not save how long the mods took: {}", e.toString());
			}
		}, "WarpThread-ModTimesWriter");
		writer.setDaemon(true);
		writer.start();
	}

	static Map<String, Long> read(Path file) {
		Map<String, Long> times = new TreeMap<>();
		try {
			if (Files.isRegularFile(file)) {
				for (String line : Files.readAllLines(file)) {
					int split = line.indexOf('=');
					if (split > 0) {
						times.put(line.substring(0, split), Math.max(1L, Long.parseLong(line.substring(split + 1)) * 1_000L));
					}
				}
			}
		} catch (IOException | RuntimeException ignored) {
			// Only the order gets worse without them.
		}
		return times;
	}

	/** One line for each mod, with the time in microseconds. */
	static void write(Path file, Map<String, Long> times) throws IOException {
		StringBuilder text = new StringBuilder();
		times.forEach((id, nanos) -> text.append(id).append('=').append(nanos / 1_000L).append('\n'));
		AtomicFileIO.writeStringAtomically(file, text.toString());
	}
}
