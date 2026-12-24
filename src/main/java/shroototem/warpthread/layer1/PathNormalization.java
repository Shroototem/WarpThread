package shroototem.warpthread.layer1;

import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

public final class PathNormalization {
	public record ResolvedZipLocation(Path archivePath, String subPrefix) {
	}

	private static final boolean IS_WINDOWS =
		System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

	private PathNormalization() {
	}

	public static String canonicalArchiveKey(Path archivePath) {
		Path normalized = archivePath.toAbsolutePath().normalize();
		String raw = normalized.toString().replace('\\', '/');
		return IS_WINDOWS ? raw.toLowerCase(Locale.ROOT) : raw;
	}

	public static String normalizeRelative(Path base, Path child) {
		Path rel = base.toAbsolutePath().normalize().relativize(child.toAbsolutePath().normalize());
		String raw = rel.toString().replace('\\', '/');
		return collapseSlashes(raw, true);
	}

	public static String normalizeZipEntryPath(String rawName) {
		if (rawName == null || rawName.isEmpty()) {
			return "";
		}
		String replaced = rawName.indexOf('\\') >= 0 ? rawName.replace('\\', '/') : rawName;
		return collapseSlashes(replaced, true);
	}

	public static String normalizePrefix(String prefix) {
		String normalized = normalizeZipEntryPath(prefix);
		while (normalized.endsWith("/")) {
			normalized = normalized.substring(0, normalized.length() - 1);
		}
		return normalized.isEmpty() ? "" : normalized + "/";
	}

	public static Optional<ResolvedZipLocation> extractArchivePathFromZipFsPath(Path path) {
		if (path == null) {
			return Optional.empty();
		}
		try {
			if (path.getFileSystem() == FileSystems.getDefault()) {
				return Optional.empty();
			}
			URI uri = path.toUri();
			if (!"jar".equalsIgnoreCase(uri.getScheme())) {
				return Optional.empty();
			}
			String ssp = uri.getRawSchemeSpecificPart();
			int sep = ssp.indexOf("!/");
			String fileUriPart;
			String subPart;
			if (sep >= 0) {
				fileUriPart = ssp.substring(0, sep);
				subPart = ssp.substring(sep + 2);
			} else {
				int bang = ssp.indexOf('!');
				if (bang >= 0) {
					fileUriPart = ssp.substring(0, bang);
					subPart = ssp.substring(bang + 1);
				} else {
					fileUriPart = ssp;
					subPart = "";
				}
			}
			URI fileUri = URI.create(fileUriPart);
			if (!"file".equalsIgnoreCase(fileUri.getScheme())) {
				return Optional.empty();
			}
			Path archivePath = Path.of(fileUri).toAbsolutePath().normalize();
			String decodedSub = subPart.isEmpty() ? "" : URI.create("file:///" + subPart).getPath();
			String normalizedSub = decodedSub.isEmpty() ? "" : normalizePrefix(decodedSub);
			return Optional.of(new ResolvedZipLocation(archivePath, normalizedSub));
		} catch (Exception ignored) {
			return Optional.empty();
		}
	}

	private static String collapseSlashes(String input, boolean stripLeading) {
		int len = input.length();
		// Nearly every path is clean already.
		if (input.indexOf("//") < 0 && !(stripLeading && len > 0 && input.charAt(0) == '/')) {
			return input;
		}
		StringBuilder sb = new StringBuilder(len);
		boolean prevSlash = stripLeading;
		for (int i = 0; i < len; i++) {
			char c = input.charAt(i);
			if (c == '/') {
				if (!prevSlash) {
					sb.append('/');
					prevSlash = true;
				}
			} else {
				sb.append(c);
				prevSlash = false;
			}
		}
		return sb.toString();
	}
}
