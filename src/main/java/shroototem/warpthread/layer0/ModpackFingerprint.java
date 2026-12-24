package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

public record ModpackFingerprint(long high, long low) {
	public String toHex() {
		return String.format(Locale.ROOT, "%016x%016x", this.high, this.low);
	}

	public static ModpackFingerprint fromHex(String hex) {
		if (hex == null) {
			throw new IllegalArgumentException("Fingerprint hex cannot be null");
		}
		String trimmed = hex.trim();
		if (trimmed.length() != 32) {
			throw new IllegalArgumentException("Expected 32 hex chars for ModpackFingerprint, got " + trimmed.length());
		}
		long high = Long.parseUnsignedLong(trimmed.substring(0, 16), 16);
		long low = Long.parseUnsignedLong(trimmed.substring(16, 32), 16);
		return new ModpackFingerprint(high, low);
	}

	public void save(Path file) throws IOException {
		AtomicFileIO.writeStringAtomically(file, toHex() + "\n");
	}

	public static Optional<ModpackFingerprint> load(Path file) {
		if (!Files.isRegularFile(file)) {
			return Optional.empty();
		}
		try {
			String text = Files.readString(file, StandardCharsets.UTF_8).trim();
			return Optional.of(fromHex(text));
		} catch (IOException | IllegalArgumentException ignored) {
			return Optional.empty();
		}
	}
}
