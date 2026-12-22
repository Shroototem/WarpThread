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

public final class AtlasCacheCodec {
	private static final int MAX_ATLAS_CACHE_BYTES = 512 * 1024 * 1024;
	private static final ValueLayout.OfByte BYTE_LAYOUT = ValueLayout.JAVA_BYTE;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfFloat FLOAT_LE = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	private AtlasCacheCodec() {
	}

	public static String fileNameFor(String atlasLocation) {
		String lower = atlasLocation.toLowerCase(Locale.ROOT);
		StringBuilder sb = new StringBuilder(ArenaCacheManager.ATLAS_FILE_PREFIX.length() + lower.length() + 4);
		sb.append(ArenaCacheManager.ATLAS_FILE_PREFIX);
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
		AtlasCacheData.CachedAtlasData data
	) throws IOException {
		String fileName = fileNameFor(data.atlasLocation());
		byte[] payload = encodePayload(data);
		if (payload.length > MAX_ATLAS_CACHE_BYTES) {
			throw new IOException("Atlas cache exceeds max size (" + payload.length + " bytes) for " + data.atlasLocation());
		}
		int crc = BinaryHeader.computeCrc32(payload, 0, payload.length);
		BinaryHeader header = new BinaryHeader(
			BinaryHeader.ATLAS_MAGIC,
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			fingerprint.high(),
			fingerprint.low(),
			payload.length,
			crc,
			0
		);

		cacheManager.writeCacheFileAtomically(fileName, channel -> {
			ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
			header.writeTo(headerBuf);
			headerBuf.flip();
			AtomicFileIO.writeFully(channel, headerBuf);
			AtomicFileIO.writeFully(channel, ByteBuffer.wrap(payload));
		});
	}

	public static Optional<AtlasCacheData.CachedAtlasData> read(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String atlasLocation,
		int expectedRequestedMipLevel,
		int expectedMaxTextureSize,
		long expectedPackListHash
	) {
		String fileName = fileNameFor(atlasLocation);
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(fileName)) {
			AtlasCacheData.CachedAtlasData decoded = mapped.withSegment(segment -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(segment);
					header.validate(
						BinaryHeader.ATLAS_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						segment
					);
					return decodePayload(
						segment,
						BinaryHeader.SIZE,
						mapped.byteSize(),
						atlasLocation,
						expectedRequestedMipLevel,
						expectedMaxTextureSize,
						expectedPackListHash
					);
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

	private static byte[] encodePayload(AtlasCacheData.CachedAtlasData data) throws IOException {
		ByteArrayOutputStream baos = new ByteArrayOutputStream(64 * 1024);
		ByteBuffer numBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);

		writeUtf(baos, numBuf, data.atlasLocation());
		writeInt(baos, numBuf, data.atlasWidth());
		writeInt(baos, numBuf, data.atlasHeight());
		writeInt(baos, numBuf, data.finalMipLevel());
		writeInt(baos, numBuf, data.requestedMipLevel());
		writeInt(baos, numBuf, data.maxSupportedTextureSize());
		writeLong(baos, numBuf, data.packListHash());
		writeInt(baos, numBuf, data.sprites().size());

		for (AtlasCacheData.CachedSpriteData sprite : data.sprites()) {
			writeUtf(baos, numBuf, sprite.spriteId());
			writeInt(baos, numBuf, sprite.x());
			writeInt(baos, numBuf, sprite.y());
			writeInt(baos, numBuf, sprite.padding());
			writeInt(baos, numBuf, sprite.frameWidth());
			writeInt(baos, numBuf, sprite.frameHeight());
			writeInt(baos, numBuf, sprite.origWidth());
			writeInt(baos, numBuf, sprite.origHeight());
			baos.write(sprite.hasTransparent() ? 1 : 0);
			baos.write(sprite.hasTranslucent() ? 1 : 0);
			writeInt(baos, numBuf, sprite.mipmapStrategyOrdinal());
			writeFloat(baos, numBuf, sprite.alphaCutoffBias());

			AtlasCacheData.CachedAnimationData anim = sprite.animation();
			if (anim == null) {
				baos.write(0);
			} else {
				baos.write(1);
				writeInt(baos, numBuf, anim.frameRowSize());
				baos.write(anim.interpolateFrames() ? 1 : 0);
				int frameCount = anim.frameIndices().length;
				writeInt(baos, numBuf, frameCount);
				for (int i = 0; i < frameCount; i++) {
					writeInt(baos, numBuf, anim.frameIndices()[i]);
					writeInt(baos, numBuf, anim.frameTimes()[i]);
				}
			}

			byte[][] mips = sprite.mipLevelRgba();
			writeInt(baos, numBuf, mips.length);
			for (byte[] rawMip : mips) {
				byte[] compressed = Lz4BlockCodec.compress(rawMip);
				writeInt(baos, numBuf, rawMip.length);
				writeInt(baos, numBuf, compressed.length);
				baos.write(compressed);
			}
		}
		return baos.toByteArray();
	}

	public static Optional<AtlasCacheData.CachedAtlasData> readFileUnchecked(
		ArenaCacheManager cacheManager,
		ModpackFingerprint expectedFingerprint,
		String fileName
	) {
		if (!Files.isRegularFile(cacheManager.resolve(fileName))) {
			return Optional.empty();
		}
		try (MappedCacheFile mapped = cacheManager.openMapped(fileName)) {
			AtlasCacheData.CachedAtlasData decoded = mapped.withSegment(segment -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(segment);
					header.validate(
						BinaryHeader.ATLAS_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						expectedFingerprint,
						mapped.byteSize(),
						segment
					);
					return decodePayload(
						segment,
						BinaryHeader.SIZE,
						mapped.byteSize(),
						null,
						-1,
						-1,
						0L,
						false
					);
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

	private static AtlasCacheData.CachedAtlasData decodePayload(
		MemorySegment seg,
		long start,
		long end,
		String expectedAtlasLocation,
		int expectedRequestedMipLevel,
		int expectedMaxTextureSize,
		long expectedPackListHash
	) throws IOException {
		return decodePayload(
			seg, start, end,
			expectedAtlasLocation, expectedRequestedMipLevel, expectedMaxTextureSize, expectedPackListHash,
			true
		);
	}

	private static AtlasCacheData.CachedAtlasData decodePayload(
		MemorySegment seg,
		long start,
		long end,
		String expectedAtlasLocation,
		int expectedRequestedMipLevel,
		int expectedMaxTextureSize,
		long expectedPackListHash,
		boolean checkExpectations
	) throws IOException {
		Cursor c = new Cursor(seg, start, end);
		String atlasLocation = c.readUtf();
		if (checkExpectations && !atlasLocation.equals(expectedAtlasLocation)) {
			return null;
		}
		int atlasWidth = c.readInt();
		int atlasHeight = c.readInt();
		int finalMipLevel = c.readInt();
		int requestedMipLevel = c.readInt();
		int maxTextureSize = c.readInt();
		long packListHash = c.readLong();
		int spriteCount = c.readInt();

		if ((checkExpectations && (requestedMipLevel != expectedRequestedMipLevel
			|| maxTextureSize != expectedMaxTextureSize
			|| packListHash != expectedPackListHash))
			|| atlasWidth <= 0 || atlasHeight <= 0 || finalMipLevel < 0 || spriteCount < 0) {
			return null;
		}

		record RawSprite(
			String spriteId,
			int x,
			int y,
			int padding,
			int frameWidth,
			int frameHeight,
			int origWidth,
			int origHeight,
			boolean hasTransparent,
			boolean hasTranslucent,
			int mipStrategyOrd,
			float alphaCutoffBias,
			AtlasCacheData.CachedAnimationData anim,
			int[] uncompressedLens,
			byte[][] compressedMips
		) {
		}

		List<RawSprite> rawSprites = new ArrayList<>(spriteCount);
		for (int i = 0; i < spriteCount; i++) {
			String spriteId = c.readUtf();
			int x = c.readInt();
			int y = c.readInt();
			int padding = c.readInt();
			int frameWidth = c.readInt();
			int frameHeight = c.readInt();
			int origWidth = c.readInt();
			int origHeight = c.readInt();
			boolean hasTransparent = c.readBool();
			boolean hasTranslucent = c.readBool();
			int mipStrategyOrd = c.readInt();
			float alphaCutoffBias = c.readFloat();

			AtlasCacheData.CachedAnimationData anim = null;
			if (c.readBool()) {
				int frameRowSize = c.readInt();
				boolean interpolate = c.readBool();
				int frameCount = c.readInt();
				if (frameCount < 0 || frameCount > 100_000) {
					return null;
				}
				int[] indices = new int[frameCount];
				int[] times = new int[frameCount];
				for (int f = 0; f < frameCount; f++) {
					indices[f] = c.readInt();
					times[f] = c.readInt();
				}
				anim = new AtlasCacheData.CachedAnimationData(frameRowSize, interpolate, indices, times);
			}

			int mipCount = c.readInt();
			if (mipCount != finalMipLevel + 1) {
				return null;
			}
			int[] uncompressedLens = new int[mipCount];
			byte[][] compressedMips = new byte[mipCount][];
			for (int m = 0; m < mipCount; m++) {
				uncompressedLens[m] = c.readInt();
				int compressedLen = c.readInt();
				compressedMips[m] = c.readBytes(compressedLen);
			}

			rawSprites.add(new RawSprite(
				spriteId,
				x,
				y,
				padding,
				frameWidth,
				frameHeight,
				origWidth,
				origHeight,
				hasTransparent,
				hasTranslucent,
				mipStrategyOrd,
				alphaCutoffBias,
				anim,
				uncompressedLens,
				compressedMips
			));
		}

		if (c.pos != end) {
			return null;
		}

		List<AtlasCacheData.CachedSpriteData> sprites;
		try {
			var stream = spriteCount >= 32 ? rawSprites.parallelStream() : rawSprites.stream();
			sprites = stream.map(raw -> {
				int mipCount = raw.compressedMips().length;
				byte[][] mips = new byte[mipCount][];
				try {
					for (int m = 0; m < mipCount; m++) {
						mips[m] = Lz4BlockCodec.decompress(raw.compressedMips()[m], raw.uncompressedLens()[m]);
					}
				} catch (IOException e) {
					throw new java.io.UncheckedIOException(e);
				}
				return new AtlasCacheData.CachedSpriteData(
					raw.spriteId(),
					raw.x(),
					raw.y(),
					raw.padding(),
					raw.frameWidth(),
					raw.frameHeight(),
					raw.origWidth(),
					raw.origHeight(),
					raw.hasTransparent(),
					raw.hasTranslucent(),
					raw.mipStrategyOrd(),
					raw.alphaCutoffBias(),
					raw.anim(),
					mips
				);
			}).toList();
		} catch (java.io.UncheckedIOException e) {
			throw e.getCause();
		}
		return new AtlasCacheData.CachedAtlasData(
			atlasLocation,
			atlasWidth,
			atlasHeight,
			finalMipLevel,
			requestedMipLevel,
			maxTextureSize,
			packListHash,
			sprites
		);
	}

	private static void writeUtf(ByteArrayOutputStream out, ByteBuffer buf, String value) throws IOException {
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		writeInt(out, buf, bytes.length);
		out.write(bytes);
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

	private static void writeFloat(ByteArrayOutputStream out, ByteBuffer buf, float v) {
		buf.clear();
		buf.putFloat(v);
		out.write(buf.array(), 0, 4);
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
				throw new IOException("Truncated atlas cache buffer");
			}
		}

		boolean readBool() throws IOException {
			require(1L);
			return this.seg.get(BYTE_LAYOUT, this.pos++) != 0;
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
