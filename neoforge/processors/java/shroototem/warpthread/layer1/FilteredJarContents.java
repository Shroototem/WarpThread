package shroototem.warpthread.layer1;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import java.util.jar.Manifest;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.jarcontents.JarFileContents;
import net.neoforged.fml.jarcontents.JarResource;
import net.neoforged.fml.jarcontents.JarResourceVisitor;

/**
 * Wraps a {@link JarFileContents} with a {@link JarNameFilter} that includes directory prefixes so
 * {@link #visitContent(String, JarResourceVisitor)} and file lookups return immediately when the jar cannot
 * contain the requested folder or path, avoiding full {@code ZipEntry} iteration across hundreds of mod jars.
 */
public final class FilteredJarContents implements JarContents {
	private final JarFileContents delegate;
	private final JarNameFilter filter;

	FilteredJarContents(JarFileContents delegate, JarNameFilter filter) {
		this.delegate = delegate;
		this.filter = filter;
	}

	private static String stripEdgeSlashes(String raw) {
		int start = 0;
		int end = raw.length();
		while (start < end && raw.charAt(start) == '/') {
			start++;
		}
		while (end > start && raw.charAt(end - 1) == '/') {
			end--;
		}
		return (start == 0 && end == raw.length()) ? raw : raw.substring(start, end);
	}

	private boolean mayContainPath(String relativePath) {
		if (relativePath == null) {
			return true;
		}
		String norm = stripEdgeSlashes(relativePath);
		return norm.isEmpty() || !FilteredModuleReader.checkPlain(norm) || this.filter.mayContain(norm);
	}

	@Override
	public void visitContent(String startingFolder, JarResourceVisitor visitor) {
		if (startingFolder != null && !startingFolder.isEmpty()) {
			String folder = stripEdgeSlashes(startingFolder);
			if (!folder.isEmpty() && FilteredModuleReader.checkPlain(folder) && !this.filter.mayContain(folder)) {
				return;
			}
		}
		this.delegate.visitContent(startingFolder, visitor);
	}

	@Override
	public boolean containsFile(String relativePath) {
		return mayContainPath(relativePath) && this.delegate.containsFile(relativePath);
	}

	@Override
	public JarResource get(String relativePath) {
		return mayContainPath(relativePath) ? this.delegate.get(relativePath) : null;
	}

	@Override
	public Optional<URI> findFile(String relativePath) {
		return mayContainPath(relativePath) ? this.delegate.findFile(relativePath) : Optional.empty();
	}

	@Override
	public InputStream openFile(String relativePath) throws IOException {
		return mayContainPath(relativePath) ? this.delegate.openFile(relativePath) : null;
	}

	@Override
	public byte[] readFile(String relativePath) throws IOException {
		return mayContainPath(relativePath) ? this.delegate.readFile(relativePath) : null;
	}

	@Override
	public Optional<String> getChecksum() {
		return this.delegate.getChecksum();
	}

	@Override
	public Path getPrimaryPath() {
		return this.delegate.getPrimaryPath();
	}

	@Override
	public Collection<Path> getContentRoots() {
		return this.delegate.getContentRoots();
	}

	@Override
	public Manifest getManifest() {
		return this.delegate.getManifest();
	}

	@Override
	public void close() {
		this.delegate.close();
	}

	@Override
	public String toString() {
		return this.delegate.toString();
	}
}
