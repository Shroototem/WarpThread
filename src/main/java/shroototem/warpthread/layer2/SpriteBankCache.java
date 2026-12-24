package shroototem.warpthread.layer2;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.Lz4BlockCodec;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class SpriteBankCache {
	private static final long MAX_BANK_CACHE_BYTES = 512L * 1024L * 1024L;
	private static final int FLAG_TRANSPARENT = 1;
	private static final int FLAG_TRANSLUCENT = 2;
	private static final int FLAG_ANIMATED = 4;
	private static final int WRITE_BUFFER_BYTES = 256 * 1024;

	private static final ValueLayout.OfByte BYTE_LAYOUT = ValueLayout.JAVA_BYTE;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfFloat FLOAT_LE = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	public record CachedBankSprite(
		String spriteId,
		int frameWidth,
		int frameHeight,
		int origWidth,
		int origHeight,
		boolean hasTransparent,
		boolean hasTranslucent,
		int mipStrategyOrdinal,
		float alphaCutoffBias,
		AtlasCacheData.CachedAnimationData animation,
		byte[] mip0Rgba
	) {
	}

	public record BankData(String atlasLocation, long packListHash, List<CachedBankSprite> sprites) {
	}

	public record PreloadedBank(
		String atlasLocation,
		long packListHash,
		ConcurrentHashMap<String, CachedBankSprite> sprites
	) {
		public CachedBankSprite takeSprite(String spriteId) {
			return this.sprites.remove(spriteId);
		}
	}

	private record EntryMeta(
		String spriteId,
		long dataOffset,
		int compressedMip0Len,
		int uncompressedMip0Len,
		int frameWidth,
		int frameHeight,
		int origWidth,
		int origHeight,
		byte flags,
		int mipStrategyOrdinal,
		float alphaCutoffBias,
		long animOffset
	) {
	}

	private SpriteBankCache() {
	}

	public static String fileNameFor(String atlasLocation) {
		String lower = atlasLocation.toLowerCase(Locale.ROOT);
		StringBuilder sb = new StringBuilder(ArenaCacheManager.SPRITE_BANK_FILE_PREFIX.length() + lower.length() + 4);
		sb.append(ArenaCacheManager.SPRITE_BANK_FILE_PREFIX);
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

	public static boolean exists(ArenaCacheManager cacheManager, String atlasLocation) {
		return Files.isRegularFile(cacheManager.resolve(fileNameFor(atlasLocation)));
	}

	public static void write(
		ArenaCacheManager cacheManager,
		ModpackFingerprint fingerprint,
		BankData data
	) throws IOException {
		String fileName = fileNameFor(data.atlasLocation());
		List<CachedBankSprite> sprites = data.sprites();
		int spriteCount = sprites.size();
		byte[] atlasBytes = data.atlasLocation().getBytes(StandardCharsets.UTF_8);

		record CompressedSprite(
			byte[] idBytes,
			byte[] compressedMip0,
			int uncompressedMip0Len,
			CachedBankSprite sprite,
			int animBlockBytes
		) {
		}

		var stream = spriteCount >= 64 ? sprites.parallelStream() : sprites.stream();
		List<CompressedSprite> prepared = stream.map(s -> {
			byte[] idBytes = s.spriteId().getBytes(StandardCharsets.UTF_8);
			byte[] raw = s.mip0Rgba();
			byte[] compressed = Lz4BlockCodec.compress(raw);
			AtlasCacheData.CachedAnimationData anim = s.animation();
			int animBytes = anim == null ? 0 : (4 + 1 + 4 + anim.frameIndices().length * 8);
			return new CompressedSprite(idBytes, compressed, raw.length, s, animBytes);
		}).toList();

		// Fixed TOC fields per entry: dataOffset(8) + compLen(4) + uncompLen(4) + frameW(4) + frameH(4)
		// + origW(4) + origH(4) + flags(1) + mipStrategy(1) + alphaCutoff(4) + animOffset(8) = 46 bytes.
		final int fixedTocBytes = 46;
		long payloadHeaderSize = 4L + atlasBytes.length + 8L + 4L;
		long tocSizeAcc = 0L;
		long blobSizeAcc = 0L;
		for (CompressedSprite cs : prepared) {
			tocSizeAcc += 4L + cs.idBytes().length + fixedTocBytes;
			blobSizeAcc += cs.animBlockBytes() + cs.compressedMip0().length;
		}
		final long tocSize = tocSizeAcc;
		final long payloadSize = payloadHeaderSize + tocSize + blobSizeAcc;
		if (payloadSize > MAX_BANK_CACHE_BYTES) {
			throw new IOException("Sprite bank cache exceeds max size (" + payloadSize + " bytes) for " + data.atlasLocation());
		}

		cacheManager.writeCacheFileAtomically(fileName, channel -> {
			channel.position(BinaryHeader.SIZE);
			CRC32 crc = new CRC32();
			ByteBuffer buf = ByteBuffer.allocate(WRITE_BUFFER_BYTES).order(ByteOrder.LITTLE_ENDIAN);

			putInt(channel, buf, crc, atlasBytes.length);
			putBytes(channel, buf, crc, atlasBytes);
			putLong(channel, buf, crc, data.packListHash());
			putInt(channel, buf, crc, spriteCount);

			long cursor = BinaryHeader.SIZE + payloadHeaderSize + tocSize;
			for (CompressedSprite cs : prepared) {
				CachedBankSprite s = cs.sprite();
				long animOffset = cs.animBlockBytes() > 0 ? cursor : -1L;
				cursor += cs.animBlockBytes();
				long dataOffset = cursor;
				cursor += cs.compressedMip0().length;

				byte flags = 0;
				if (s.hasTransparent()) {
					flags |= FLAG_TRANSPARENT;
				}
				if (s.hasTranslucent()) {
					flags |= FLAG_TRANSLUCENT;
				}
				if (s.animation() != null) {
					flags |= FLAG_ANIMATED;
				}

				putInt(channel, buf, crc, cs.idBytes().length);
				putBytes(channel, buf, crc, cs.idBytes());
				putLong(channel, buf, crc, dataOffset);
				putInt(channel, buf, crc, cs.compressedMip0().length);
				putInt(channel, buf, crc, cs.uncompressedMip0Len());
				putInt(channel, buf, crc, s.frameWidth());
				putInt(channel, buf, crc, s.frameHeight());
				putInt(channel, buf, crc, s.origWidth());
				putInt(channel, buf, crc, s.origHeight());
				putByte(channel, buf, crc, flags);
				putByte(channel, buf, crc, (byte) s.mipStrategyOrdinal());
				putFloat(channel, buf, crc, s.alphaCutoffBias());
				putLong(channel, buf, crc, animOffset);
			}

			for (CompressedSprite cs : prepared) {
				AtlasCacheData.CachedAnimationData anim = cs.sprite().animation();
				if (anim != null) {
					putInt(channel, buf, crc, anim.frameRowSize());
					putByte(channel, buf, crc, (byte) (anim.interpolateFrames() ? 1 : 0));
					int[] indices = anim.frameIndices();
					int[] times = anim.frameTimes();
					putInt(channel, buf, crc, indices.length);
					for (int i = 0; i < indices.length; i++) {
						putInt(channel, buf, crc, indices[i]);
						putInt(channel, buf, crc, times[i]);
					}
				}
				putBytes(channel, buf, crc, cs.compressedMip0());
			}
			flush(channel, buf, crc);

			BinaryHeader header = new BinaryHeader(
				BinaryHeader.SPRITE_BANK_MAGIC,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				fingerprint.high(),
				fingerprint.low(),
				payloadSize,
				(int) crc.getValue(),
				0
			);
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			header.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFullyAt(channel, headerBuf, 0L);
		});
	}

	public static Optional<Reader> openReader(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String atlasLocation,
		long expectedPackListHash
	) {
		String fileName = fileNameFor(atlasLocation);
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		MappedCacheFile mapped;
		try {
			mapped = cacheManager.openMapped(fileName);
		} catch (IOException _) {
			return Optional.empty();
		}

		try {
			Map<String, EntryMeta> index = mapped.withSegment(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.SPRITE_BANK_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						seg
					);
					return readToc(seg, BinaryHeader.SIZE, mapped.byteSize(), atlasLocation, expectedPackListHash);
				} catch (IOException _) {
					return null;
				}
			});
			if (index == null) {
				cacheManager.closeMapping(fileName);
				mapped.close();
				return Optional.empty();
			}
			return Optional.of(new Reader(cacheManager, fileName, mapped, index));
		} catch (Throwable _) {
			cacheManager.closeMapping(fileName);
			mapped.close();
			return Optional.empty();
		}
	}

	public static Optional<PreloadedBank> preloadFile(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String fileName
	) {
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(fileName)) {
			record TocHeader(String atlasLocation, long packListHash, Map<String, EntryMeta> entries) {
			}
			TocHeader toc = mapped.withSegment(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.SPRITE_BANK_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						seg
					);
					Cursor c = new Cursor(seg, BinaryHeader.SIZE, mapped.byteSize());
					String atlasLocation = c.readUtf();
					long packListHash = c.readLong();
					int spriteCount = c.readInt();
					if (spriteCount < 0 || spriteCount > 500_000) {
						return null;
					}
					Map<String, EntryMeta> entries = readTocEntries(c, spriteCount, mapped.byteSize());
					return entries == null ? null : new TocHeader(atlasLocation, packListHash, entries);
				} catch (IOException _) {
					return null;
				}
			});
			if (toc == null) {
				return Optional.empty();
			}
			ConcurrentHashMap<String, CachedBankSprite> decoded =
				new ConcurrentHashMap<>((int) (toc.entries().size() / 0.75f) + 1);
			Reader reader = new Reader(cacheManager, fileName, mapped, toc.entries());
			toc.entries().values().parallelStream().forEach(meta -> {
				CachedBankSprite sprite = reader.decodeMeta(meta);
				if (sprite != null) {
					decoded.put(meta.spriteId(), sprite);
				}
			});
			return Optional.of(new PreloadedBank(toc.atlasLocation(), toc.packListHash(), decoded));
		} catch (Throwable _) {
			return Optional.empty();
		} finally {
			cacheManager.closeMapping(fileName);
		}
	}

	private static Map<String, EntryMeta> readToc(
		MemorySegment seg,
		long start,
		long end,
		String expectedAtlasLocation,
		long expectedPackListHash
	) throws IOException {
		Cursor c = new Cursor(seg, start, end);
		String atlasLocation = c.readUtf();
		if (!atlasLocation.equals(expectedAtlasLocation)) {
			return null;
		}
		long packListHash = c.readLong();
		int spriteCount = c.readInt();
		if (packListHash != expectedPackListHash || spriteCount < 0 || spriteCount > 500_000) {
			return null;
		}
		return readTocEntries(c, spriteCount, end);
	}

	private static Map<String, EntryMeta> readTocEntries(Cursor c, int spriteCount, long end) throws IOException {
		Map<String, EntryMeta> map = new HashMap<>((int) (spriteCount / 0.75f) + 1);
		for (int i = 0; i < spriteCount; i++) {
			String spriteId = c.readUtf();
			long dataOffset = c.readLong();
			int compLen = c.readInt();
			int uncompLen = c.readInt();
			int frameW = c.readInt();
			int frameH = c.readInt();
			int origW = c.readInt();
			int origH = c.readInt();
			byte flags = c.readByte();
			int mipStrategyOrd = c.readByte() & 0xFF;
			float alphaCutoffBias = c.readFloat();
			long animOffset = c.readLong();
			if (dataOffset < BinaryHeader.SIZE || compLen < 0 || uncompLen < 0
				|| dataOffset + compLen > end
				|| frameW <= 0 || frameH <= 0 || origW <= 0 || origH <= 0) {
				return null;
			}
			if ((flags & FLAG_ANIMATED) != 0 && (animOffset < BinaryHeader.SIZE || animOffset >= end)) {
				return null;
			}
			map.put(spriteId, new EntryMeta(
				spriteId, dataOffset, compLen, uncompLen,
				frameW, frameH, origW, origH,
				flags, mipStrategyOrd, alphaCutoffBias, animOffset
			));
		}
		return map;
	}

	public static final class Reader implements AutoCloseable {
		private final ArenaCacheManager cacheManager;
		private final String fileName;
		private final MappedCacheFile mappedFile;
		private final Map<String, EntryMeta> index;
		private final AtomicBoolean closed = new AtomicBoolean(false);

		private Reader(
			ArenaCacheManager cacheManager,
			String fileName,
			MappedCacheFile mappedFile,
			Map<String, EntryMeta> index
		) {
			this.cacheManager = cacheManager;
			this.fileName = fileName;
			this.mappedFile = mappedFile;
			this.index = index;
		}

		public int size() {
			return this.index.size();
		}

		public CachedBankSprite readSprite(String spriteId) {
			if (this.closed.get()) {
				return null;
			}
			EntryMeta meta = this.index.get(spriteId);
			return meta == null ? null : decodeMeta(meta);
		}

		private CachedBankSprite decodeMeta(EntryMeta meta) {
			try {
				byte[] compressed = this.mappedFile.copyBytes(meta.dataOffset(), meta.compressedMip0Len());
				byte[] mip0 = Lz4BlockCodec.decompress(compressed, meta.uncompressedMip0Len());
				AtlasCacheData.CachedAnimationData anim = null;
				if ((meta.flags() & FLAG_ANIMATED) != 0 && meta.animOffset() >= BinaryHeader.SIZE) {
					anim = readAnimationAt(meta.animOffset());
				}
				return new CachedBankSprite(
					meta.spriteId(),
					meta.frameWidth(),
					meta.frameHeight(),
					meta.origWidth(),
					meta.origHeight(),
					(meta.flags() & FLAG_TRANSPARENT) != 0,
					(meta.flags() & FLAG_TRANSLUCENT) != 0,
					meta.mipStrategyOrdinal(),
					meta.alphaCutoffBias(),
					anim,
					mip0
				);
			} catch (Throwable _) {
				return null;
			}
		}

		private AtlasCacheData.CachedAnimationData readAnimationAt(long offset) throws IOException {
			long fileSize = this.mappedFile.byteSize();
			if (offset < BinaryHeader.SIZE || fileSize - offset < 9L) {
				throw new IOException("Truncated sprite bank animation header");
			}
			byte[] hdr = this.mappedFile.copyBytes(offset, 9);
			ByteBuffer hb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN);
			int frameRowSize = hb.getInt();
			boolean interpolate = hb.get() != 0;
			int frameCount = hb.getInt();
			if (frameCount < 0 || frameCount > 100_000 || fileSize - (offset + 9L) < (long) frameCount * 8L) {
				throw new IOException("Invalid sprite bank animation frame count: " + frameCount);
			}
			int[] indices = new int[frameCount];
			int[] times = new int[frameCount];
			if (frameCount > 0) {
				byte[] frameBytes = this.mappedFile.copyBytes(offset + 9L, frameCount * 8);
				ByteBuffer fb = ByteBuffer.wrap(frameBytes).order(ByteOrder.LITTLE_ENDIAN);
				for (int i = 0; i < frameCount; i++) {
					indices[i] = fb.getInt();
					times[i] = fb.getInt();
				}
			}
			return new AtlasCacheData.CachedAnimationData(frameRowSize, interpolate, indices, times);
		}

		@Override
		public void close() {
			if (!this.closed.compareAndSet(false, true)) {
				return;
			}
			this.cacheManager.closeMapping(this.fileName);
			this.mappedFile.close();
		}
	}

	private static void ensure(FileChannel channel, ByteBuffer buf, CRC32 crc, int bytes) throws IOException {
		if (buf.remaining() < bytes) {
			flush(channel, buf, crc);
		}
	}

	private static void flush(FileChannel channel, ByteBuffer buf, CRC32 crc) throws IOException {
		if (buf.position() > 0) {
			buf.flip();
			crc.update(buf.array(), buf.arrayOffset() + buf.position(), buf.remaining());
			AtomicFileIO.writeFully(channel, buf);
			buf.clear();
		}
	}

	private static void putByte(FileChannel channel, ByteBuffer buf, CRC32 crc, byte v) throws IOException {
		ensure(channel, buf, crc, 1);
		buf.put(v);
	}

	private static void putInt(FileChannel channel, ByteBuffer buf, CRC32 crc, int v) throws IOException {
		ensure(channel, buf, crc, 4);
		buf.putInt(v);
	}

	private static void putLong(FileChannel channel, ByteBuffer buf, CRC32 crc, long v) throws IOException {
		ensure(channel, buf, crc, 8);
		buf.putLong(v);
	}

	private static void putFloat(FileChannel channel, ByteBuffer buf, CRC32 crc, float v) throws IOException {
		ensure(channel, buf, crc, 4);
		buf.putFloat(v);
	}

	private static void putBytes(FileChannel channel, ByteBuffer buf, CRC32 crc, byte[] data) throws IOException {
		if (data.length == 0) {
			return;
		}
		if (data.length > buf.remaining()) {
			flush(channel, buf, crc);
		}
		if (data.length >= buf.capacity()) {
			crc.update(data, 0, data.length);
			AtomicFileIO.writeFully(channel, ByteBuffer.wrap(data));
		} else {
			buf.put(data);
		}
	}

	private static final class Cursor {
		final MemorySegment seg;
		final long end;
		long pos;

		Cursor(MemorySegment seg, long start, long end) {
			this.seg = seg;
			this.pos = start;
			this.end = end;
		}

		private void require(long count) throws IOException {
			if (count < 0L || this.end - this.pos < count) {
				throw new IOException("Truncated sprite bank buffer");
			}
		}

		byte readByte() throws IOException {
			require(1L);
			return this.seg.get(BYTE_LAYOUT, this.pos++);
		}

		int readInt() throws IOException {
			require(4L);
			int v = this.seg.get(INT_LE, this.pos);
			this.pos += 4L;
			return v;
		}

		long readLong() throws IOException {
			require(8L);
			long v = this.seg.get(LONG_LE, this.pos);
			this.pos += 8L;
			return v;
		}

		float readFloat() throws IOException {
			require(4L);
			float v = this.seg.get(FLOAT_LE, this.pos);
			this.pos += 4L;
			return v;
		}

		byte[] readBytes(int length) throws IOException {
			require(length);
			byte[] out = new byte[length];
			if (length > 0) {
				MemorySegment.copy(this.seg, BYTE_LAYOUT, this.pos, out, 0, length);
				this.pos += length;
			}
			return out;
		}

		String readUtf() throws IOException {
			int len = readInt();
			return new String(readBytes(len), StandardCharsets.UTF_8);
		}
	}
}
