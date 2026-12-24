package shroototem.warpthread.layer2;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.Lz4BlockCodec;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class UnihexCacheCodec {
	public static final byte KIND_BYTE_8 = 1;
	public static final byte KIND_SHORT_16 = 2;
	public static final byte KIND_INT_24 = 3;
	public static final byte KIND_INT_32 = 4;

	private static final int MAX_COMPRESSED_BYTES = 64 * 1024 * 1024;
	private static final int MAX_UNCOMPRESSED_BYTES = 128 * 1024 * 1024;
	private static final int MAX_GLYPHS = 2_000_000;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	public record CachedUnihexGlyph(int codepoint, byte kind, byte left, byte right, byte[] rawBytes) {
	}

	public record CachedUnihexTable(String key, long configHash, List<CachedUnihexGlyph> glyphs) {
	}

	private UnihexCacheCodec() {
	}

	public static int expectedRawLength(byte kind) {
		return switch (kind) {
			case KIND_BYTE_8 -> 16;
			case KIND_SHORT_16 -> 32;
			case KIND_INT_24, KIND_INT_32 -> 64;
			default -> -1;
		};
	}

	public static String fileNameFor(String key) {
		String lower = key.toLowerCase(Locale.ROOT);
		StringBuilder sb = new StringBuilder(ArenaCacheManager.UNIHEX_FILE_PREFIX.length() + lower.length() + 4);
		sb.append(ArenaCacheManager.UNIHEX_FILE_PREFIX);
		for (int i = 0; i < lower.length(); i++) {
			char c = lower.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
				sb.append(c);
			} else {
				sb.append('_');
			}
		}
		sb.append(".bin");
		return sb.toString();
	}

	public static void write(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		CachedUnihexTable table
	) throws IOException {
		String fileName = fileNameFor(table.key());
		byte[] rawPayload = encodeRaw(table);
		if (rawPayload.length > MAX_UNCOMPRESSED_BYTES) {
			throw new IOException("Unihex cache raw payload too large: " + rawPayload.length);
		}
		byte[] compressed = Lz4BlockCodec.compress(rawPayload);
		if (compressed.length > MAX_COMPRESSED_BYTES) {
			throw new IOException("Unihex cache compressed payload too large: " + compressed.length);
		}

		ByteBuffer payload = ByteBuffer.allocate(4 + compressed.length).order(ByteOrder.LITTLE_ENDIAN);
		payload.putInt(rawPayload.length);
		payload.put(compressed);
		byte[] payloadBytes = payload.array();

		int crc = BinaryHeader.computeCrc32(payloadBytes, 0, payloadBytes.length);
		BinaryHeader header = new BinaryHeader(
			BinaryHeader.UNIHEX_MAGIC,
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			fingerprint.high(),
			fingerprint.low(),
			payloadBytes.length,
			crc,
			0
		);

		cacheManager.writeCacheFileAtomically(fileName, channel -> {
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			header.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFully(channel, headerBuf);
			AtomicFileIO.writeFully(channel, ByteBuffer.wrap(payloadBytes));
		});
	}

	public static Optional<CachedUnihexTable> read(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String expectedKey,
		long expectedConfigHash
	) {
		String fileName = fileNameFor(expectedKey);
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(fileName)) {
			CachedUnihexTable decoded = mapped.withSegment(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.UNIHEX_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						seg
					);
					if (header.payloadSize() < 4L || header.payloadSize() > MAX_COMPRESSED_BYTES + 4L) {
						return null;
					}
					int uncompLen = seg.get(INT_LE, BinaryHeader.SIZE);
					if (uncompLen <= 0 || uncompLen > MAX_UNCOMPRESSED_BYTES) {
						return null;
					}
					int compLen = (int) (header.payloadSize() - 4L);
					byte[] comp = new byte[compLen];
					if (compLen > 0) {
						MemorySegment.copy(seg, ValueLayout.JAVA_BYTE, BinaryHeader.SIZE + 4L, comp, 0, compLen);
					}
					byte[] raw = Lz4BlockCodec.decompress(comp, uncompLen);
					return decodeRaw(raw, expectedKey, expectedConfigHash);
				} catch (IOException _) {
					return null;
				}
			});
			return Optional.ofNullable(decoded);
		} catch (IOException _) {
			return Optional.empty();
		} finally {
			cacheManager.closeMapping(fileName);
		}
	}

	private static byte[] encodeRaw(CachedUnihexTable table) throws IOException {
		byte[] keyBytes = table.key().getBytes(StandardCharsets.UTF_8);
		int estimated = 4 + keyBytes.length + 8 + 4 + table.glyphs().size() * 40;
		ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(256, estimated));
		ByteBuffer num = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);

		writeInt(out, num, keyBytes.length);
		out.write(keyBytes);
		writeLong(out, num, table.configHash());
		writeInt(out, num, table.glyphs().size());

		for (CachedUnihexGlyph glyph : table.glyphs()) {
			int expectedLen = expectedRawLength(glyph.kind());
			if (expectedLen <= 0 || glyph.rawBytes() == null || glyph.rawBytes().length != expectedLen) {
				throw new IOException("Invalid unihex glyph kind/length for codepoint " + glyph.codepoint());
			}
			writeInt(out, num, glyph.codepoint());
			out.write(glyph.kind());
			out.write(glyph.left());
			out.write(glyph.right());
			out.write(glyph.rawBytes(), 0, expectedLen);
		}
		return out.toByteArray();
	}

	public static Optional<CachedUnihexTable> readFileUnchecked(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String fileName
	) {
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(fileName)) {
			CachedUnihexTable decoded = mapped.withSegment(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.UNIHEX_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						seg
					);
					if (header.payloadSize() < 4L || header.payloadSize() > MAX_COMPRESSED_BYTES + 4L) {
						return null;
					}
					int uncompLen = seg.get(INT_LE, BinaryHeader.SIZE);
					if (uncompLen <= 0 || uncompLen > MAX_UNCOMPRESSED_BYTES) {
						return null;
					}
					int compLen = (int) (header.payloadSize() - 4L);
					byte[] comp = new byte[compLen];
					if (compLen > 0) {
						MemorySegment.copy(seg, ValueLayout.JAVA_BYTE, BinaryHeader.SIZE + 4L, comp, 0, compLen);
					}
					byte[] raw = Lz4BlockCodec.decompress(comp, uncompLen);
					return decodeRaw(raw, null, 0L, false);
				} catch (IOException _) {
					return null;
				}
			});
			return Optional.ofNullable(decoded);
		} catch (IOException _) {
			return Optional.empty();
		} finally {
			cacheManager.closeMapping(fileName);
		}
	}

	private static CachedUnihexTable decodeRaw(byte[] raw, String expectedKey, long expectedConfigHash)
		throws IOException {
		return decodeRaw(raw, expectedKey, expectedConfigHash, true);
	}

	private static CachedUnihexTable decodeRaw(
		byte[] raw,
		String expectedKey,
		long expectedConfigHash,
		boolean checkExpectations
	) throws IOException {
		ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
		if (buf.remaining() < 16) {
			return null;
		}
		int keyLen = buf.getInt();
		if (keyLen < 0 || buf.remaining() < keyLen + 12) {
			return null;
		}
		byte[] keyBytes = new byte[keyLen];
		buf.get(keyBytes);
		String key = new String(keyBytes, StandardCharsets.UTF_8);
		long configHash = buf.getLong();
		int glyphCount = buf.getInt();
		if ((checkExpectations && (!key.equals(expectedKey) || configHash != expectedConfigHash))
			|| glyphCount < 0 || glyphCount > MAX_GLYPHS) {
			return null;
		}

		List<CachedUnihexGlyph> glyphs = new ArrayList<>(glyphCount);
		for (int i = 0; i < glyphCount; i++) {
			if (buf.remaining() < 7) {
				return null;
			}
			int cp = buf.getInt();
			byte kind = buf.get();
			byte left = buf.get();
			byte right = buf.get();
			int rawLen = expectedRawLength(kind);
			if (rawLen <= 0 || buf.remaining() < rawLen) {
				return null;
			}
			byte[] data = new byte[rawLen];
			buf.get(data);
			glyphs.add(new CachedUnihexGlyph(cp, kind, left, right, data));
		}
		if (buf.hasRemaining()) {
			return null;
		}
		return new CachedUnihexTable(key, configHash, glyphs);
	}

	private static void writeInt(ByteArrayOutputStream out, ByteBuffer buf, int v) {
		buf.clear();
		buf.putInt(v);
		out.write(buf.array(), 0, 4);
	}

	private static void writeLong(ByteArrayOutputStream out, ByteBuffer buf, long v) {
		buf.clear();
		buf.putLong(v);
		out.write(buf.array(), 0, 8);
	}
}
