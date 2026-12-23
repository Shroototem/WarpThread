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

	private final ResourceManager manager;
	private final Map<FileToIdConverter, FutureTask<Queue<Map<Identifier, Resource>>>> listings = new HashMap<>();

	private ListingAhead(ResourceManager manager) {
		this.manager = manager;
	}

	/** Starts listing the folders for the calling thread, which must call {@link #end} when it is done. */
	public static void begin(ResourceManager manager, Collection<FileToIdConverter> folders, Executor executor) {
		if (folders.size() < 2) {
			return;
		}
		Map<FileToIdConverter, Integer> uses = new HashMap<>();
		for (FileToIdConverter folder : folders) {
			uses.merge(folder, 1, Integer::sum);
		}
		ListingAhead ahead = new ListingAhead(manager);
		uses.forEach((folder, count) -> ahead.listings.put(folder, new FutureTask<>(() -> list(manager, folder, count))));
		CURRENT.set(ahead);
		try {
			ahead.listings.values().forEach(executor::execute);
		} catch (RuntimeException _) {
			// The rest is listed when it is asked for.
		}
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
			ahead == null || ahead.manager != manager ? null : ahead.listings.get(folder);
		if (task == null) {
			return null;
		}
		// Does nothing if a helper has started on it already.
		task.run();
		try {
			return task.get().poll();
		} catch (ExecutionException _) {
			// The game lists it itself and gets the error.
			return null;
		} catch (InterruptedException _) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	public static void end() {
		CURRENT.remove();
	}
}
