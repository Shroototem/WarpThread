package shroototem.warpthread.layer1;

import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * A compact summary of the file names in one jar that can rule names out. A "no" is certain, a "maybe" has to
 * be checked in the jar. Takes about two bytes per file and one memory access per question.
 */
final class JarNameFilter {
	private static final String VERSIONS = "META-INF/versions/";
	private static final int NAMES_PER_WORD = 4;

	private final long[] words;

	private JarNameFilter(int names) {
		int wanted = Math.max(1, names / NAMES_PER_WORD);
		this.words = new long[Integer.highestOneBit(wanted) << 1];
	}

	/** Reads the names from the open jar itself, so the filter always fits what the jar would answer. */
	static JarNameFilter of(JarFile jar) {
		// Names of versioned files can also be asked for without their prefix, which adds a few more.
		JarNameFilter filter = new JarNameFilter(jar.size());
		Enumeration<JarEntry> entries = jar.entries();
		while (entries.hasMoreElements()) {
			filter.add(entries.nextElement().getName());
		}
		return filter;
	}

	/**
	 * The same for a loader that also finds folders. It reads the jar in its own way, so this gives up on a jar
	 * with unusual names, which the two might understand differently.
	 *
	 * @return null if the jar has such names
	 */
	static JarNameFilter withFolders(JarFile jar) {
		JarNameFilter filter = new JarNameFilter(jar.size());
		Enumeration<JarEntry> entries = jar.entries();
		String lastDir = "";
		while (entries.hasMoreElements()) {
			String name = entries.nextElement().getName();
			int len = name.length();
			boolean isDir = len > 0 && name.charAt(len - 1) == '/';
			String path = isDir ? name.substring(0, len - 1) : name;
			if (!FilteredModuleReader.checkPlain(path)) {
				return null;
			}
			filter.add(name);
			int dirEnd = isDir ? path.length() : path.lastIndexOf('/');
			if (dirEnd <= 0) {
				continue;
			}
			if (dirEnd == lastDir.length() && path.regionMatches(0, lastDir, 0, dirEnd)) {
				continue;
			}
			String dir = dirEnd == path.length() ? path : path.substring(0, dirEnd);
			lastDir = dir;
			for (int end = dir.length(); end > 0; end = dir.lastIndexOf('/', end - 1)) {
				filter.put(end == dir.length() ? dir : dir.substring(0, end));
			}
		}
		return filter;
	}

	private void add(String name) {
		if (name.endsWith("/")) {
			return;
		}
		put(name);
		if (name.startsWith(VERSIONS)) {
			int slash = name.indexOf('/', VERSIONS.length());
			if (slash > 0) {
				put(name.substring(slash + 1));
			}
		}
	}

	private void put(String name) {
		long mixed = mix(name);
		this.words[word(mixed)] |= bits(mixed);
	}

	/** @param name a path without empty, "." or ".." parts and with "/" as separator */
	boolean mayContain(String name) {
		long mixed = mix(name);
		long bits = bits(mixed);
		return (this.words[word(mixed)] & bits) == bits;
	}

	private int word(long mixed) {
		return (int) (mixed >>> 32) & this.words.length - 1;
	}

	private static long bits(long mixed) {
		return 1L << (mixed & 63) | 1L << (mixed >>> 6 & 63) | 1L << (mixed >>> 12 & 63);
	}

	private static long mix(String name) {
		long mixed = name.hashCode() * 0x9E3779B97F4A7C15L;
		mixed = (mixed ^ mixed >>> 32) * 0xD6E8FEB86659FD93L;
		return mixed ^ mixed >>> 32;
	}
}
