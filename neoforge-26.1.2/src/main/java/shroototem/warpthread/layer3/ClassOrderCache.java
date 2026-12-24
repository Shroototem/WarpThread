package shroototem.warpthread.layer3;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class ClassOrderCache {
	private static final ValueLayout.OfByte BYTE_LAYOUT = ValueLayout.JAVA_BYTE;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	private static final String[] EXCLUDED_PREFIXES = {
		"java.",
		"javax.",
		"jdk.",
		"sun.",
		"com.sun.",
		"org.spongepowered.",
		"net.fabricmc.loader.",
		"org.objectweb.asm.",
		"org.slf4j.",
		"org.apache.logging.",
		"shroototem.warpthread.",
		"org.lwjgl.",
		"com.llamalad7.",
		"com.bawnorton.",
		"com.mojang.blaze3d.opengl.",
		"com.mojang.blaze3d.systems.",
		"com.mojang.blaze3d.platform."
	};

	private ClassOrderCache() {
	}

	public static boolean isEligibleForPrefetch(String className) {
		if (className == null || className.isBlank()) {
			return false;
		}
		if (className.indexOf('/') >= 0) {
			return false;
		}
		if (className.contains("$$") || className.contains("$Lambda") || className.startsWith("jdk.proxy")) {
			return false;
		}
		for (String prefix : EXCLUDED_PREFIXES) {
			if (className.startsWith(prefix)) {
				return false;
			}
		}
		return true;
	}

	public static void write(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		List<String> orderedClasses
	) throws IOException {
		Set<String> deduped = new LinkedHashSet<>(orderedClasses.size());
		for (String name : orderedClasses) {
			if (isEligibleForPrefetch(name)) {
				deduped.add(name);
			}
		}

		ByteArrayOutputStream payloadOut = new ByteArrayOutputStream(Math.max(1024, deduped.size() * 48));
		ByteBuffer intBuf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
		putInt(payloadOut, intBuf, deduped.size());
		for (String name : deduped) {
			byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
			putInt(payloadOut, intBuf, bytes.length);
			payloadOut.write(bytes);
		}
		byte[] payload = payloadOut.toByteArray();
		int crc = BinaryHeader.computeCrc32(payload, 0, payload.length);
		BinaryHeader header = new BinaryHeader(
			BinaryHeader.CLASS_ORDER_MAGIC,
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			fingerprint.high(),
			fingerprint.low(),
			payload.length,
			crc,
			0
		);

		cacheManager.writeCacheFileAtomically(ArenaCacheManager.CLASS_ORDER_FILE, channel -> {
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			header.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFully(channel, headerBuf);
			AtomicFileIO.writeFully(channel, ByteBuffer.wrap(payload));
		});
	}

	/** Also reads a list that was made with other mods. Classes that are gone since then just cannot be loaded. */
	public static Optional<List<String>> read(ArenaCacheManager cacheManager) {
		if (!Files.isRegularFile(cacheManager.resolve(ArenaCacheManager.CLASS_ORDER_FILE))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(ArenaCacheManager.CLASS_ORDER_FILE)) {
			List<String> classes = mapped.withSegment(segment -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(segment);
					header.validate(
						BinaryHeader.CLASS_ORDER_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						new ModpackFingerprint(header.fingerprintHigh(), header.fingerprintLow()),
						mapped.byteSize(),
						segment
					);
					long pos = BinaryHeader.SIZE;
					long end = mapped.byteSize();
					if (end - pos < 4L) {
						return null;
					}
					int count = segment.get(INT_LE, pos);
					pos += 4L;
					if (count < 0 || count > 200_000) {
						return null;
					}
					List<String> result = new ArrayList<>(count);
					for (int i = 0; i < count; i++) {
						if (end - pos < 4L) {
							return null;
						}
						int len = segment.get(INT_LE, pos);
						pos += 4L;
						if (len < 0 || end - pos < len) {
							return null;
						}
						byte[] bytes = new byte[len];
						if (len > 0) {
							java.lang.foreign.MemorySegment.copy(segment, BYTE_LAYOUT, pos, bytes, 0, len);
							pos += len;
						}
						result.add(new String(bytes, StandardCharsets.UTF_8));
					}
					return pos == end ? result : null;
				} catch (IOException _) {
					return null;
				}
			});
			return Optional.ofNullable(classes);
		} catch (IOException _) {
			return Optional.empty();
		} finally {
			cacheManager.closeMapping(ArenaCacheManager.CLASS_ORDER_FILE);
		}
	}

	private static void putInt(ByteArrayOutputStream out, ByteBuffer buf, int value) {
		buf.clear();
		buf.putInt(value);
		out.write(buf.array(), 0, 4);
	}
}
