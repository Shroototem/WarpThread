package shroototem.warpthread.layer1;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * An atlas lists its texture folders one after the other. This lists them side by side beforehand, and hands
 * each listing to the thread that prepared it when that thread asks for the folder.
 */
public final class ListingAhead {
	private static final ThreadLocal<ListingAhead> CURRENT = new ThreadLocal<>();

	private static final Identifier ANY_FILE = Ids.of("warpthread", "any_file");

	private final ResourceManager manager;
	private final Map<String, FutureTask<Queue<Map<Identifier, Resource>>>> listings = new HashMap<>();

	private ListingAhead(ResourceManager manager) {
		this.manager = manager;
	}

	/** Starts listing the folders for the calling thread, which must call {@link #end} when it is done. */
	public static void begin(ResourceManager manager, Collection<FileToIdConverter> folders, Executor executor) {
		if (folders.size() < 2) {
			return;
		}
		Map<String, Integer> uses = new HashMap<>();
		Map<String, FileToIdConverter> byKey = new HashMap<>();
		for (FileToIdConverter folder : folders) {
			uses.merge(key(folder), 1, Integer::sum);
			byKey.put(key(folder), folder);
		}
		ListingAhead ahead = new ListingAhead(manager);
		uses.forEach((key, count) -> ahead.listings.put(key, new FutureTask<>(() -> list(manager, byKey.get(key), count))));
		CURRENT.set(ahead);
		try {
			ahead.listings.values().forEach(executor::execute);
		} catch (RuntimeException ignored) {
			// The rest is listed when it is asked for.
		}
	}

	/** Older versions of the game do not say whether two folders are the same. */
	private static String key(FileToIdConverter folder) {
		return folder.idToFile(ANY_FILE).getPath();
	}

	private static Queue<Map<Identifier, Resource>> list(ResourceManager manager, FileToIdConverter folder, int uses) {
		// This may be the thread that asked, and then it must not wait for itself.
		ListingAhead current = CURRENT.get();
		CURRENT.remove();
		try {
			Queue<Map<Identifier, Resource>> result = new ArrayDeque<>();
			Map<Identifier, Resource> listing = folder.listMatchingResources(manager);
			result.add(listing);
			// Everybody gets a map of their own, as they would from the game. Copying a sorted map is quick.
			if (listing.getClass() == TreeMap.class) {
				for (int i = 1; i < uses; i++) {
					result.add(new TreeMap<>((TreeMap<Identifier, Resource>) listing));
				}
			}
			return result;
		} finally {
			if (current != null) {
				CURRENT.set(current);
			}
		}
	}

	/** @return the listing prepared for this thread, or null if the game should list the folder itself */
	public static Map<Identifier, Resource> take(ResourceManager manager, FileToIdConverter folder) {
		ListingAhead ahead = CURRENT.get();
		FutureTask<Queue<Map<Identifier, Resource>>> task =
			ahead == null || ahead.manager != manager ? null : ahead.listings.get(key(folder));
		if (task == null) {
			return null;
		}
		// Does nothing if a helper has started on it already.
		task.run();
		try {
			return task.get().poll();
		} catch (ExecutionException ignored) {
			// The game lists it itself and gets the error.
			return null;
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	public static void end() {
		CURRENT.remove();
	}
}
