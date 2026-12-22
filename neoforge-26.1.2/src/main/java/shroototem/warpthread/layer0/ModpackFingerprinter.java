package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import shroototem.warpthread.layer1.PathNormalization;

public final class ModpackFingerprinter {
	private static final int MAX_CONFIG_CONTENT_BYTES = 4 * 1024 * 1024;
	private static final byte[] DOMAIN_TAG = "WARPTHREAD_FINGERPRINT_V1".getBytes(StandardCharsets.UTF_8);

	private ModpackFingerprinter() {
	}

	public static ModpackFingerprint compute(FingerprintInputs inputs) {
		MessageDigest digest = createSha256();
		updateString(digest, DOMAIN_TAG);
		updateString(digest, inputs.minecraftVersion());
		updateString(digest, inputs.loaderVersion());
		updateString(digest, inputs.javaVersion());
		updateInt(digest, inputs.schemaVersion());

		hashDirectoryMetadata(digest, "MODS", inputs.modsDir(), 2, false);
		hashDirectoryMetadata(digest, "RESOURCEPACKS", inputs.resourcePacksDir(), 2, true);
		hashMixinPluginConfigs(digest, inputs.configDir(), inputs.mixinPluginModIds());

		byte[] hash = digest.digest();
		ByteBuffer buf = ByteBuffer.wrap(hash);
		return new ModpackFingerprint(buf.getLong(), buf.getLong());
	}

	public static Set<String> detectMixinPluginModIds() {
		Set<String> modIds = new LinkedHashSet<>();
		try {
			Class<?> loadingModListClass = Class.forName("net.neoforged.fml.loading.LoadingModList");
			Object modList = loadingModListClass.getMethod("get").invoke(null);
			if (modList != null) {
				Object modFilesObj = loadingModListClass.getMethod("getModFiles").invoke(modList);
				if (modFilesObj instanceof List<?> modFiles) {
					for (Object fileInfoObj : modFiles) {
						if (fileInfoObj == null) {
							continue;
						}
						Object mixinsObj = fileInfoObj.getClass()
							.getMethod("getConfigList", String[].class)
							.invoke(fileInfoObj, (Object) new String[]{"mixins"});
						if (mixinsObj instanceof List<?> mixins && !mixins.isEmpty()) {
							Object modsObj = fileInfoObj.getClass().getMethod("getMods").invoke(fileInfoObj);
							if (modsObj instanceof List<?> mods) {
								for (Object modInfo : mods) {
									if (modInfo != null) {
										Object id = modInfo.getClass().getMethod("getModId").invoke(modInfo);
										if (id instanceof String s && !s.isBlank()) {
											modIds.add(s);
										}
									}
								}
							}
						}
					}
				}
			}
		} catch (Throwable _) {
			// FML LoadingModList may be absent in unit tests or unusual launch environments.
		}
		return modIds;
	}

	private static void hashDirectoryMetadata(
		MessageDigest digest,
		String sectionTag,
		Path dir,
		int maxDepth,
		boolean resourcePackFilter
	) {
		updateString(digest, sectionTag);
		if (dir == null || !Files.isDirectory(dir)) {
			updateInt(digest, 0);
			return;
		}
		List<FileMeta> entries = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(dir, maxDepth)) {
			walk.filter(Files::isRegularFile).forEach(file -> {
				Path namePath = file.getFileName();
				if (namePath == null) {
					return;
				}
				String name = namePath.toString();
				if (name.startsWith(".") || name.endsWith(".tmp")) {
					return;
				}
				if ("MODS".equals(sectionTag)) {
					String lower = name.toLowerCase(Locale.ROOT);
					if (lower.startsWith("warpthread") && lower.endsWith(".jar")) {
						return;
					}
				}
				String relPath = PathNormalization.normalizeRelative(dir, file);
				if (resourcePackFilter && !isRelevantResourcePackFile(relPath, name)) {
					return;
				}
				try {
					BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
					entries.add(new FileMeta(relPath, attrs.size(), attrs.lastModifiedTime().toMillis()));
				} catch (IOException _) {
					// Skip unreadable transient files.
				}
			});
		} catch (IOException _) {
			// Directory unreadable; treat as empty section.
		}
		entries.sort(Comparator.comparing(FileMeta::relativePath));
		updateInt(digest, entries.size());
		for (FileMeta meta : entries) {
			updateString(digest, meta.relativePath());
			updateLong(digest, meta.byteSize());
			updateLong(digest, meta.lastModifiedMillis());
		}
	}

	private static boolean isRelevantResourcePackFile(String relPath, String fileName) {
		String lower = fileName.toLowerCase(Locale.ROOT);
		if (!relPath.contains("/")) {
			return lower.endsWith(".zip") || lower.endsWith(".jar");
		}
		return lower.equals("pack.mcmeta");
	}

	private static void hashMixinPluginConfigs(MessageDigest digest, Path configDir, Set<String> mixinPluginModIds) {
		updateString(digest, "MIXIN_PLUGIN_CONFIGS");
		if (mixinPluginModIds == null || mixinPluginModIds.isEmpty()) {
			updateInt(digest, 0);
			return;
		}
		List<String> sortedModIds = new ArrayList<>(mixinPluginModIds);
		sortedModIds.sort(String::compareTo);
		updateInt(digest, sortedModIds.size());
		for (String modId : sortedModIds) {
			updateString(digest, modId);
			List<Path> matchedFiles = findMatchingConfigFiles(configDir, modId);
			updateInt(digest, matchedFiles.size());
			for (Path file : matchedFiles) {
				String relPath = PathNormalization.normalizeRelative(configDir, file);
				updateString(digest, relPath);
				try {
					BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
					long size = attrs.size();
					updateLong(digest, size);
					if (size <= MAX_CONFIG_CONTENT_BYTES) {
						updateInt(digest, 1);
						byte[] content = Files.readAllBytes(file);
						digest.update(content);
						digest.update((byte) 0);
					} else {
						updateInt(digest, 0);
						updateLong(digest, attrs.lastModifiedTime().toMillis());
					}
				} catch (IOException _) {
					updateLong(digest, -1L);
				}
			}
		}
	}

	private static boolean isRuntimeStateFile(String fileName) {
		String lower = fileName.toLowerCase(Locale.ROOT);
		return lower.endsWith(".db")
			|| lower.endsWith(".txt")
			|| lower.endsWith(".dat")
			|| lower.endsWith(".bin")
			|| lower.endsWith(".log")
			|| lower.endsWith(".cache")
			|| lower.endsWith(".bak")
			|| lower.endsWith(".old")
			|| lower.endsWith(".lock")
			|| lower.endsWith(".tmp");
	}

	private static List<Path> findMatchingConfigFiles(Path configDir, String modId) {
		List<Path> matched = new ArrayList<>();
		if (configDir == null || !Files.isDirectory(configDir) || modId == null || modId.isBlank()) {
			return matched;
		}
		String lowerModId = modId.toLowerCase(Locale.ROOT);
		try (Stream<Path> direct = Files.list(configDir)) {
			direct.filter(Files::isRegularFile).forEach(file -> {
				Path namePath = file.getFileName();
				if (namePath == null) {
					return;
				}
				String name = namePath.toString();
				if (isRuntimeStateFile(name)) {
					return;
				}
				String lowerName = name.toLowerCase(Locale.ROOT);
				if (lowerName.equals(lowerModId)
					|| lowerName.startsWith(lowerModId + ".")
					|| lowerName.startsWith(lowerModId + "-")
					|| lowerName.startsWith(lowerModId + "_")) {
					matched.add(file);
				}
			});
		} catch (IOException _) {
			// Ignore unreadable config directory.
		}
		Path modSubDir = configDir.resolve(modId);
		if (Files.isDirectory(modSubDir)) {
			try (Stream<Path> subWalk = Files.walk(modSubDir)) {
				subWalk.filter(Files::isRegularFile).forEach(file -> {
					Path namePath = file.getFileName();
					if (namePath != null && !isRuntimeStateFile(namePath.toString())) {
						matched.add(file);
					}
				});
			} catch (IOException _) {
				// Ignore unreadable mod config subdirectory.
			}
		}
		matched.sort(Comparator.comparing(file -> PathNormalization.normalizeRelative(configDir, file)));
		return matched;
	}

	private static MessageDigest createSha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 MessageDigest unavailable", e);
		}
	}

	private static void updateString(MessageDigest digest, String value) {
		byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
		updateString(digest, bytes);
	}

	private static void updateString(MessageDigest digest, byte[] bytes) {
		updateInt(digest, bytes.length);
		digest.update(bytes);
		digest.update((byte) 0);
	}

	private static void updateInt(MessageDigest digest, int value) {
		digest.update((byte) (value >>> 24));
		digest.update((byte) (value >>> 16));
		digest.update((byte) (value >>> 8));
		digest.update((byte) value);
	}

	private static void updateLong(MessageDigest digest, long value) {
		digest.update((byte) (value >>> 56));
		digest.update((byte) (value >>> 48));
		digest.update((byte) (value >>> 40));
		digest.update((byte) (value >>> 32));
		digest.update((byte) (value >>> 24));
		digest.update((byte) (value >>> 16));
		digest.update((byte) (value >>> 8));
		digest.update((byte) value);
	}

	private record FileMeta(String relativePath, long byteSize, long lastModifiedMillis) {
	}
}
