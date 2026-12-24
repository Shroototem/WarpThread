package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executor;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforgespi.language.IModInfo;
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

	private final Path file;
	private final LongestChainFirst executor;
	private List<String> ids = List.of();

	private ModBuildOrder(Path file, Executor workers) {
		this.file = file;
		this.executor = new LongestChainFirst(workers, Math.min(MAX_WORKERS, Runtime.getRuntime().availableProcessors()), this::plan);
	}

	/** @return null if the computer has too few processors for the order to matter */
	public static ModBuildOrder create(Path file, Executor workers) {
		return Runtime.getRuntime().availableProcessors() < MIN_CPUS ? null : new ModBuildOrder(file, workers);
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
		List<ModContainer> mods = ModList.get().getSortedMods();
		LoadingModList loading = FMLLoader.getCurrent().getLoadingModList();
		Map<String, Long> known = read(this.file);
		Map<IModInfo, Integer> positions = new IdentityHashMap<>();
		List<String> names = new ArrayList<>(mods.size());
		int[][] predecessors = new int[mods.size()][];
		long[] costs = new long[mods.size()];
		for (int i = 0; i < predecessors.length; i++) {
			IModInfo mod = mods.get(i).getModInfo();
			positions.put(mod, i);
			names.add(mod.getModId());
			predecessors[i] = loading.getDependencies(mod).stream().mapToInt(positions::get).distinct().toArray();
			Long time = known.get(mod.getModId());
			costs[i] = time != null ? time : BASE_NANOS + NANOS_PER_CLASS * classCount(mod);
		}
		this.ids = names;
		return new LongestChainFirst.Plan(predecessors, costs);
	}

	private static int classCount(IModInfo mod) {
		return mod.getOwningFile().getFile().getScanResult().getClasses().size();
	}

	/** Remembers how long the mods took. Must be called after all of them are built. */
	public void save() {
		long[] nanos = this.executor.measured();
		if (nanos.length == 0 || nanos.length != this.ids.size()) {
			return;
		}
		Map<String, Long> times = new TreeMap<>();
		for (int i = 0; i < nanos.length; i++) {
			if (nanos[i] > 0L) {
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
		} catch (IOException | RuntimeException _) {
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
