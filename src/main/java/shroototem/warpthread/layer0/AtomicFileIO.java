package shroototem.warpthread.layer0;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

public final class AtomicFileIO {
	@FunctionalInterface
	public interface ChannelWriter {
		void write(FileChannel channel) throws IOException;
	}

	private AtomicFileIO() {
	}

	public static void writeAtomically(Path target, ChannelWriter writer) throws IOException {
		Path normalizedTarget = target.toAbsolutePath().normalize();
		Path parent = normalizedTarget.getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Path tempFile = normalizedTarget.resolveSibling(
			normalizedTarget.getFileName().toString() + "." + UUID.randomUUID() + ".tmp"
		);
		boolean moved = false;
		try {
			try (FileChannel channel = FileChannel.open(
				tempFile,
				StandardOpenOption.CREATE_NEW,
				StandardOpenOption.WRITE,
				StandardOpenOption.TRUNCATE_EXISTING
			)) {
				writer.write(channel);
				try {
					channel.force(false);
				} catch (IOException ignored) {
					// Some virtual or pseudo-filesystems reject force(); safe to ignore after closing.
				}
			}
			try {
				Files.move(tempFile, normalizedTarget, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ignored) {
				Files.move(tempFile, normalizedTarget, StandardCopyOption.REPLACE_EXISTING);
			}
			moved = true;
		} finally {
			if (!moved) {
				try {
					Files.deleteIfExists(tempFile);
				} catch (IOException ignored) {
					// Best-effort cleanup of abandoned temp file.
				}
			}
		}
	}

	public static void writeBytesAtomically(Path target, byte[] data) throws IOException {
		writeAtomically(target, channel -> writeFully(channel, ByteBuffer.wrap(data)));
	}

	public static void writeStringAtomically(Path target, String utf8Text) throws IOException {
		writeBytesAtomically(target, utf8Text.getBytes(StandardCharsets.UTF_8));
	}

	public static void writeFully(FileChannel channel, ByteBuffer buffer) throws IOException {
		while (buffer.hasRemaining()) {
			channel.write(buffer);
		}
	}

	public static void writeFullyAt(FileChannel channel, ByteBuffer buffer, long position) throws IOException {
		long pos = position;
		while (buffer.hasRemaining()) {
			int written = channel.write(buffer, pos);
			pos += written;
		}
	}
}
