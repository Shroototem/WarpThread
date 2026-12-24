package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class ArenaCacheManager implements AutoCloseable {
	public static final String BOOT_HISTORY_FILE = "boot_history.dat";
	public static final String FINGERPRINT_FILE = "fingerprint.dat";
	public static final String VFS_INDEX_FILE = "vfs_index.bin";
	public static final String HOT_ASSETS_FILE = "hot_assets.bin";
	public static final String ATLAS_FILE_PREFIX = "atlas_";
	public static final String UNIHEX_FILE_PREFIX = "unihex_";
	public static final String SPRITE_BANK_FILE_PREFIX = "sprite_bank_";
	public static final String LISTINGS_FILE = "resource_listings.txt";
	public static final String CLASS_ORDER_FILE = "class_order.bin";
	public static final String MOD_TIMES_FILE = "mod_times.txt";
	public static final String MIXIN_CLASSES_FILE = "mixin_classes.txt";
	public static final String MODEL_CACHE_FILE = "models_cache.bin";
	public static final String BYTECODE_CACHE_FILE = "bytecode_cache.bin";

	private final Path cacheDir;
	private final ConcurrentHashMap<String, MappedCacheFile> openMappings = new ConcurrentHashMap<>();

	public ArenaCacheManager(Path cacheDir) {
		this.cacheDir = cacheDir.toAbsolutePath().normalize();
	}

	public Path cacheDir() {
		return this.cacheDir;
	}

	public Path resolve(String fileName) {
		return this.cacheDir.resolve(fileName).normalize();
	}

	public void ensureDirectory() throws IOException {
		Files.createDirectories(this.cacheDir);
	}

	public MappedCacheFile openMapped(String fileName) throws IOException {
		closeMapping(fileName);
		MappedCacheFile mapped = MappedCacheFile.openReadOnly(resolve(fileName));
		MappedCacheFile previous = this.openMappings.put(fileName, mapped);
		if (previous != null) {
			previous.close();
		}
		return mapped;
	}

	public void closeMapping(String fileName) {
		MappedCacheFile existing = this.openMappings.remove(fileName);
		if (existing != null) {
			existing.close();
		}
	}

	public void closeAll() {
		Iterator<Map.Entry<String, MappedCacheFile>> it = this.openMappings.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, MappedCacheFile> entry = it.next();
			it.remove();
			entry.getValue().close();
		}
	}

	public void writeCacheFileAtomically(String fileName, AtomicFileIO.ChannelWriter writer) throws IOException {
		closeMapping(fileName);
		ensureDirectory();
		AtomicFileIO.writeAtomically(resolve(fileName), writer);
	}

	public void writeBytesAtomically(String fileName, byte[] bytes) throws IOException {
		closeMapping(fileName);
		ensureDirectory();
		AtomicFileIO.writeBytesAtomically(resolve(fileName), bytes);
	}

	public boolean deleteCacheFile(String fileName) throws IOException {
		closeMapping(fileName);
		return Files.deleteIfExists(resolve(fileName));
	}

	public void invalidateCacheFiles(Collection<String> fileNames) {
		for (String fileName : fileNames) {
			closeMapping(fileName);
			try {
				Files.deleteIfExists(resolve(fileName));
			} catch (IOException ignored) {
				// Best-effort deletion; next write/rebuild will replace or ignore.
			}
		}
	}

	public void invalidateLayerCaches(LayerId layer) {
		switch (layer) {
			case LAYER_0_CORE -> invalidateAllDataCaches();
			case LAYER_1_VFS -> {
				closeMapping(VFS_INDEX_FILE);
				closeMapping(HOT_ASSETS_FILE);
				deleteQuietly(resolve(VFS_INDEX_FILE));
				deleteQuietly(resolve(HOT_ASSETS_FILE));
				deleteQuietly(resolve(LISTINGS_FILE));
			}
			case LAYER_2_ATLAS -> {
				invalidateByPrefix(ATLAS_FILE_PREFIX, ".bin");
				invalidateByPrefix(UNIHEX_FILE_PREFIX, ".bin");
				invalidateByPrefix(SPRITE_BANK_FILE_PREFIX, ".bin");
			}
			case LAYER_3_PREFETCH -> {
				closeMapping(CLASS_ORDER_FILE);
				deleteQuietly(resolve(CLASS_ORDER_FILE));
			}
			case LAYER_4_MODELS -> {
				closeMapping(MODEL_CACHE_FILE);
				deleteQuietly(resolve(MODEL_CACHE_FILE));
			}
			case LAYER_5_BYTECODE -> {
				closeMapping(BYTECODE_CACHE_FILE);
				deleteQuietly(resolve(BYTECODE_CACHE_FILE));
			}
		}
	}

	private void invalidateByPrefix(String prefix, String suffix) {
		Iterator<Map.Entry<String, MappedCacheFile>> it = this.openMappings.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<String, MappedCacheFile> entry = it.next();
			String name = entry.getKey();
			if (name.startsWith(prefix) && name.endsWith(suffix)) {
				it.remove();
				entry.getValue().close();
			}
		}
		if (!Files.isDirectory(this.cacheDir)) {
			return;
		}
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(this.cacheDir)) {
			for (Path entry : stream) {
				Path namePath = entry.getFileName();
				if (namePath == null) {
					continue;
				}
				String name = namePath.toString();
				if (name.startsWith(prefix) && name.endsWith(suffix) && Files.isRegularFile(entry)) {
					deleteQuietly(entry);
				}
			}
		} catch (IOException ignored) {
			// Best-effort sweep.
		}
	}

	private static void deleteQuietly(Path path) {
		try {
			Files.deleteIfExists(path);
		} catch (IOException ignored) {
			// Best-effort deletion.
		}
	}

	/**
	 * Deletes everything that has to match the installed mods exactly. What only says where to begin is kept: it
	 * is still right for all mods that stayed the same, and whatever is wrong in it is ignored.
	 */
	public void invalidateAfterModChange() {
		invalidateAllExcept(Set.of(CLASS_ORDER_FILE, MOD_TIMES_FILE, MIXIN_CLASSES_FILE));
	}

	public void invalidateAllDataCaches() {
		invalidateAllExcept(Set.of());
	}

	private void invalidateAllExcept(Set<String> kept) {
		closeAll();
		if (!Files.isDirectory(this.cacheDir)) {
			return;
		}
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(this.cacheDir)) {
			for (Path entry : stream) {
				if (Files.isRegularFile(entry) && !kept.contains(entry.getFileName().toString())) {
					try {
						Files.deleteIfExists(entry);
					} catch (IOException ignored) {
						// Best-effort cleanup of stale cache artifacts.
					}
				}
			}
		} catch (IOException ignored) {
			// Best-effort cache directory sweep.
		}
	}

	@Override
	public void close() {
		closeAll();
	}
}
