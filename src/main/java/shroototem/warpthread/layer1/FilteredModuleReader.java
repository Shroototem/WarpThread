package shroototem.warpthread.layer1;

import java.io.IOException;
import java.io.InputStream;
import java.lang.module.ModuleReader;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.stream.Stream;

/** Answers searches for files that the jar does not have at once and passes everything else on. */
final class FilteredModuleReader implements ModuleReader {
	/** The class loader asks all readers for the same name in a row, so the check of its form is only done once. */
	private static volatile String lastPlainName = "";

	private final ModuleReader delegate;
	private final JarNameFilter filter;

	FilteredModuleReader(ModuleReader delegate, JarNameFilter filter) {
		this.delegate = delegate;
		this.filter = filter;
	}

	@Override
	public Optional<URI> find(String name) throws IOException {
		return isPlain(name) && !this.filter.mayContain(name) ? Optional.empty() : this.delegate.find(name);
	}

	/** Tells whether the jar would look for exactly this name. The jar changes or rejects all others. */
	@SuppressWarnings("StringEquality")
	private static boolean isPlain(String name) {
		if (name == lastPlainName) {
			return true;
		}
		if (name == null || !checkPlain(name)) {
			return false;
		}
		lastPlainName = name;
		return true;
	}

	static boolean checkPlain(String name) {
		int length = name.length();
		int start = 0;
		for (int i = 0; i <= length; i++) {
			char c = i == length ? '/' : name.charAt(i);
			if (c == '\\') {
				return false;
			}
			if (c == '/') {
				int part = i - start;
				if (part == 0
					|| part == 1 && name.charAt(start) == '.'
					|| part == 2 && name.charAt(start) == '.' && name.charAt(start + 1) == '.') {
					return false;
				}
				start = i + 1;
			}
		}
		return true;
	}

	@Override
	public Optional<InputStream> open(String name) throws IOException {
		return this.delegate.open(name);
	}

	@Override
	public Optional<ByteBuffer> read(String name) throws IOException {
		return this.delegate.read(name);
	}

	@Override
	public void release(ByteBuffer buffer) {
		this.delegate.release(buffer);
	}

	@Override
	public Stream<String> list() throws IOException {
		return this.delegate.list();
	}

	@Override
	public void close() throws IOException {
		this.delegate.close();
	}

	@Override
	public String toString() {
		return this.delegate.toString();
	}
}
