package shroototem.warpthread.layer4;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.Lz4BlockCodec;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class ModelBinaryCache implements AutoCloseable {
	public static final int MAX_CACHED_MODELS = 250_000;
	private static final int INDEX_HEADER_SIZE = 12;
	private static final int INDEX_RECORD_SIZE = 20;
	private static final long FLUSH_DEBOUNCE_MS = 2_000L;

	private static final ValueLayout.OfByte BYTE_LAYOUT = ValueLayout.JAVA_BYTE;
	private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfLong LONG_LE = ValueLayout.JAVA_LONG_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
	private static final ValueLayout.OfFloat FLOAT_LE = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint fingerprint;
	private final Logger logger;
	private final ScheduledExecutorService writerExecutor;
	private final Object flushLock = new Object();

	private volatile MappedCacheFile mappedFile;
	private volatile Map<String, IndexEntry> indexMap = Map.of();
	private final ConcurrentHashMap<String, ModelCacheData.CachedSimpleModelData> pendingModels = new ConcurrentHashMap<>();
	private final AtomicBoolean closed = new AtomicBoolean(false);
	private ScheduledFuture<?> scheduledFlush;

	private final LongAdder deferredCount = new LongAdder();
	private final LongAdder eagerCount = new LongAdder();
	private final LongAdder lazyBakes = new LongAdder();
	private final LongAdder binaryCacheHits = new LongAdder();
	private final LongAdder reconstructSuccesses = new LongAdder();
	private final LongAdder reconstructFailures = new LongAdder();
	private final LongAdder serializedCount = new LongAdder();

	public ModelBinaryCache(ArenaCacheManager cacheManager, ModpackFingerprint fingerprint, Logger logger) {
		this.cacheManager = cacheManager;
		this.fingerprint = fingerprint;
		this.logger = logger;
		this.writerExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "WarpThread-ModelCacheWriter");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
	}

	public boolean tryLoad() {
		if (!Files.isRegularFile(this.cacheManager.resolve(ArenaCacheManager.MODEL_CACHE_FILE))) {
			return false;
		}
		try {
			MappedCacheFile mapped = this.cacheManager.openMapped(ArenaCacheManager.MODEL_CACHE_FILE);
			Map<String, IndexEntry> parsed = mapped.withSegment(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.MODEL_CACHE_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						this.fingerprint,
						mapped.byteSize(),
						seg
					);
					long payloadBase = BinaryHeader.SIZE;
					if (header.payloadSize() < INDEX_HEADER_SIZE) {
						return null;
					}
					int count = seg.get(INT_LE, payloadBase);
					int poolRelOffset = seg.get(INT_LE, payloadBase + 4L);
					int poolSize = seg.get(INT_LE, payloadBase + 8L);
					if (count < 0 || count > MAX_CACHED_MODELS || poolRelOffset < 0 || poolSize < 0) {
						return null;
					}
					long expectedPoolOff = INDEX_HEADER_SIZE + (long) count * INDEX_RECORD_SIZE;
					if (poolRelOffset != expectedPoolOff || expectedPoolOff + poolSize > header.payloadSize()) {
						return null;
					}
					long dataBlobBase = expectedPoolOff + poolSize;
					long dataBlobMax = header.payloadSize();

					Map<String, IndexEntry> map = new HashMap<>(Math.max(16, count * 2));
					for (int i = 0; i < count; i++) {
						long rowOff = payloadBase + INDEX_HEADER_SIZE + (long) i * INDEX_RECORD_SIZE;
						int keyOff = seg.get(INT_LE, rowOff);
						int keyLen = seg.get(INT_LE, rowOff + 4L);
						int uncompLen = seg.get(INT_LE, rowOff + 8L);
						int compLen = seg.get(INT_LE, rowOff + 12L);
						long dataOff = Integer.toUnsignedLong(seg.get(INT_LE, rowOff + 16L));
						if (keyOff < 0 || keyLen < 0 || keyOff > poolSize - keyLen
							|| uncompLen <= 0 || compLen < 0
							|| dataOff < dataBlobBase || dataOff + compLen > dataBlobMax) {
							return null;
						}
						byte[] keyBytes = new byte[keyLen];
						MemorySegment.copy(seg, BYTE_LAYOUT, payloadBase + poolRelOffset + keyOff, keyBytes, 0, keyLen);
						String stateKey = new String(keyBytes, StandardCharsets.UTF_8);
						map.put(stateKey, new IndexEntry(uncompLen, compLen, payloadBase + dataOff));
					}
					return map;
				} catch (IOException _) {
					return null;
				}
			});
			if (parsed == null) {
				this.cacheManager.closeMapping(ArenaCacheManager.MODEL_CACHE_FILE);
				return false;
			}
			this.mappedFile = mapped;
			this.indexMap = parsed;
			return true;
		} catch (IOException _) {
			this.cacheManager.closeMapping(ArenaCacheManager.MODEL_CACHE_FILE);
			return false;
		}
	}

	public Optional<ModelCacheData.CachedSimpleModelData> get(String stateKey) {
		if (this.closed.get() || stateKey == null) {
			return Optional.empty();
		}
		ModelCacheData.CachedSimpleModelData pending = this.pendingModels.get(stateKey);
		if (pending != null) {
			this.binaryCacheHits.increment();
			return Optional.of(pending);
		}
		MappedCacheFile mapped = this.mappedFile;
		IndexEntry entry = this.indexMap.get(stateKey);
		if (mapped == null || entry == null || !mapped.isOpen()) {
			return Optional.empty();
		}
		try {
			byte[] comp = mapped.copyBytes(entry.absoluteDataOffset(), entry.compressedLength());
			byte[] raw = Lz4BlockCodec.decompress(comp, entry.uncompressedLength());
			ModelCacheData.CachedSimpleModelData model = decodeModel(stateKey, raw);
			this.binaryCacheHits.increment();
			return Optional.of(model);
		} catch (IOException | RuntimeException _) {
			return Optional.empty();
		}
	}

	public boolean containsKey(String stateKey) {
		return stateKey != null && (this.indexMap.containsKey(stateKey) || this.pendingModels.containsKey(stateKey));
	}

	public void recordAsync(ModelCacheData.CachedSimpleModelData model) {
		if (this.closed.get() || model == null) {
			return;
		}
		if (this.indexMap.containsKey(model.stateKey())) {
			return;
		}
		if (this.indexMap.size() + this.pendingModels.size() >= MAX_CACHED_MODELS) {
			return;
		}
		if (this.pendingModels.putIfAbsent(model.stateKey(), model) == null) {
			this.serializedCount.increment();
			scheduleDebouncedFlush();
		}
	}

	public void recordPartitionStats(int eager, int deferred) {
		this.eagerCount.add(eager);
		this.deferredCount.add(deferred);
	}

	public void recordLazyBake() {
		this.lazyBakes.increment();
	}

	public void recordReconstructSuccess() {
		this.reconstructSuccesses.increment();
	}

	public void recordReconstructFailure() {
		this.reconstructFailures.increment();
	}

	public boolean flushNow() {
		synchronized (this.flushLock) {
			if (this.pendingModels.isEmpty()) {
				return false;
			}
			try {
				Map<String, EncodedBlob> merged = new HashMap<>(this.indexMap.size() + this.pendingModels.size());
				MappedCacheFile existing = this.mappedFile;
				if (existing != null && existing.isOpen()) {
					for (Map.Entry<String, IndexEntry> entry : this.indexMap.entrySet()) {
						IndexEntry r = entry.getValue();
						try {
							byte[] comp = existing.copyBytes(r.absoluteDataOffset(), r.compressedLength());
							merged.put(entry.getKey(), new EncodedBlob(r.uncompressedLength(), comp));
						} catch (RuntimeException _) {
							// Skip unreadable entry.
						}
					}
				}
				List<Map.Entry<String, ModelCacheData.CachedSimpleModelData>> newEntries =
					new ArrayList<>(this.pendingModels.entrySet());
				for (Map.Entry<String, ModelCacheData.CachedSimpleModelData> e : newEntries) {
					if (merged.size() >= MAX_CACHED_MODELS && !merged.containsKey(e.getKey())) {
						break;
					}
					byte[] raw = encodeModel(e.getValue());
					byte[] comp = Lz4BlockCodec.compress(raw);
					merged.put(e.getKey(), new EncodedBlob(raw.length, comp));
				}

				List<Map.Entry<String, EncodedBlob>> sorted = new ArrayList<>(merged.entrySet());
				sorted.sort(Map.Entry.comparingByKey());

				ByteArrayOutputStream stringPool = new ByteArrayOutputStream(sorted.size() * 32);
				ByteArrayOutputStream dataBlob = new ByteArrayOutputStream(sorted.size() * 256);
				int poolRelOffset = INDEX_HEADER_SIZE + sorted.size() * INDEX_RECORD_SIZE;

				record Row(int keyOff, int keyLen, int uncompLen, int compLen, int relDataOff) {
				}
				List<Row> rows = new ArrayList<>(sorted.size());
				for (Map.Entry<String, EncodedBlob> e : sorted) {
					byte[] keyBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
					int keyOff = stringPool.size();
					stringPool.write(keyBytes, 0, keyBytes.length);
					EncodedBlob blob = e.getValue();
					int relDataOff = dataBlob.size();
					dataBlob.write(blob.compressed(), 0, blob.compressed().length);
					rows.add(new Row(keyOff, keyBytes.length, blob.uncompressedLength(), blob.compressed().length, relDataOff));
				}

				byte[] poolBytes = stringPool.toByteArray();
				byte[] blobBytes = dataBlob.toByteArray();
				int dataBaseRel = poolRelOffset + poolBytes.length;

				ByteArrayOutputStream payloadOut = new ByteArrayOutputStream(dataBaseRel + blobBytes.length);
				ByteBuffer buf = ByteBuffer.allocate(INDEX_RECORD_SIZE).order(ByteOrder.LITTLE_ENDIAN);
				buf.putInt(sorted.size());
				buf.putInt(poolRelOffset);
				buf.putInt(poolBytes.length);
				payloadOut.write(buf.array(), 0, INDEX_HEADER_SIZE);

				for (Row row : rows) {
					buf.clear();
					buf.putInt(row.keyOff());
					buf.putInt(row.keyLen());
					buf.putInt(row.uncompLen());
					buf.putInt(row.compLen());
					buf.putInt(dataBaseRel + row.relDataOff());
					payloadOut.write(buf.array(), 0, INDEX_RECORD_SIZE);
				}
				payloadOut.write(poolBytes);
				payloadOut.write(blobBytes);
				byte[] payload = payloadOut.toByteArray();
				int crc = BinaryHeader.computeCrc32(payload, 0, payload.length);
				BinaryHeader header = new BinaryHeader(
					BinaryHeader.MODEL_CACHE_MAGIC,
					BinaryHeader.CURRENT_SCHEMA_VERSION,
					this.fingerprint.high(),
					this.fingerprint.low(),
					payload.length,
					crc,
					0
				);

				this.mappedFile = null;
				this.indexMap = Map.of();
				this.cacheManager.writeCacheFileAtomically(ArenaCacheManager.MODEL_CACHE_FILE, channel -> {
					ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
					header.writeTo(headerBuf);
					headerBuf.flip();
					AtomicFileIO.writeFully(channel, headerBuf);
					AtomicFileIO.writeFully(channel, ByteBuffer.wrap(payload));
				});

				for (Map.Entry<String, ModelCacheData.CachedSimpleModelData> e : newEntries) {
					this.pendingModels.remove(e.getKey(), e.getValue());
				}
				if (!this.closed.get()) {
					tryLoad();
				}
				return true;
			} catch (IOException t) {
				this.logger.warn("[WarpThread] Failed to flush models_cache.bin: {}", t.getMessage());
				return false;
			}
		}
	}

	private void scheduleDebouncedFlush() {
		synchronized (this.flushLock) {
			if (this.closed.get()) {
				return;
			}
			if (this.scheduledFlush != null && !this.scheduledFlush.isDone()) {
				return;
			}
			try {
				this.scheduledFlush = this.writerExecutor.schedule(this::flushNow, FLUSH_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
			} catch (Throwable _) {
				// Executor already shut down.
			}
		}
	}

	private static byte[] encodeModel(ModelCacheData.CachedSimpleModelData model) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(512);
		ByteBuffer num = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
		out.write(model.useAmbientOcclusion() ? 1 : 0);
		writeUtf(out, num, model.particleAtlasId());
		writeUtf(out, num, model.particleTextureId());
		out.write(model.particleForceTranslucent() ? 1 : 0);
		writeInt(out, num, model.quads().size());
		for (ModelCacheData.CachedQuadData q : model.quads()) {
			writeFloat(out, num, q.p0x());
			writeFloat(out, num, q.p0y());
			writeFloat(out, num, q.p0z());
			writeFloat(out, num, q.p1x());
			writeFloat(out, num, q.p1y());
			writeFloat(out, num, q.p1z());
			writeFloat(out, num, q.p2x());
			writeFloat(out, num, q.p2y());
			writeFloat(out, num, q.p2z());
			writeFloat(out, num, q.p3x());
			writeFloat(out, num, q.p3y());
			writeFloat(out, num, q.p3z());
			writeLong(out, num, q.uv0());
			writeLong(out, num, q.uv1());
			writeLong(out, num, q.uv2());
			writeLong(out, num, q.uv3());
			out.write(q.directionOrdinal());
			out.write(q.cullFaceOrdinal());
			writeUtf(out, num, q.spriteAtlasId());
			writeUtf(out, num, q.spriteTextureId());
			out.write(q.chunkLayerOrdinal());
			out.write(q.itemRenderTypeId());
			writeInt(out, num, q.tintIndex());
			out.write(q.shade() ? 1 : 0);
			writeInt(out, num, q.lightEmission());
		}
		return out.toByteArray();
	}

	private static ModelCacheData.CachedSimpleModelData decodeModel(String stateKey, byte[] raw) throws IOException {
		ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
		boolean ao = readByte(buf) != 0;
		String particleAtlas = readUtf(buf);
		String particleTex = readUtf(buf);
		boolean particleForceTrans = readByte(buf) != 0;
		int quadCount = readInt(buf);
		if (quadCount < 0 || quadCount > 100_000) {
			throw new IOException("Invalid cached quad count: " + quadCount);
		}
		List<ModelCacheData.CachedQuadData> quads = new ArrayList<>(quadCount);
		for (int i = 0; i < quadCount; i++) {
			float p0x = readFloat(buf);
			float p0y = readFloat(buf);
			float p0z = readFloat(buf);
			float p1x = readFloat(buf);
			float p1y = readFloat(buf);
			float p1z = readFloat(buf);
			float p2x = readFloat(buf);
			float p2y = readFloat(buf);
			float p2z = readFloat(buf);
			float p3x = readFloat(buf);
			float p3y = readFloat(buf);
			float p3z = readFloat(buf);
			long uv0 = readLong(buf);
			long uv1 = readLong(buf);
			long uv2 = readLong(buf);
			long uv3 = readLong(buf);
			byte dirOrd = readByte(buf);
			byte cullOrd = readByte(buf);
			String spriteAtlas = readUtf(buf);
			String spriteTex = readUtf(buf);
			byte layerOrd = readByte(buf);
			byte renderTypeId = readByte(buf);
			int tint = readInt(buf);
			boolean shade = readByte(buf) != 0;
			int light = readInt(buf);
			quads.add(new ModelCacheData.CachedQuadData(
				p0x, p0y, p0z, p1x, p1y, p1z, p2x, p2y, p2z, p3x, p3y, p3z,
				uv0, uv1, uv2, uv3,
				dirOrd, cullOrd, spriteAtlas, spriteTex, layerOrd, renderTypeId, tint, shade, light
			));
		}
		if (buf.hasRemaining()) {
			throw new IOException("Trailing bytes in cached model record");
		}
		return new ModelCacheData.CachedSimpleModelData(
			stateKey, ao, particleAtlas, particleTex, particleForceTrans, quads
		);
	}

	private static void writeUtf(ByteArrayOutputStream out, ByteBuffer buf, String s) throws IOException {
		byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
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

	private static byte readByte(ByteBuffer buf) throws IOException {
		if (buf.remaining() < 1) {
			throw new IOException("Truncated cached model byte");
		}
		return buf.get();
	}

	private static int readInt(ByteBuffer buf) throws IOException {
		if (buf.remaining() < 4) {
			throw new IOException("Truncated cached model int");
		}
		return buf.getInt();
	}

	private static long readLong(ByteBuffer buf) throws IOException {
		if (buf.remaining() < 8) {
			throw new IOException("Truncated cached model long");
		}
		return buf.getLong();
	}

	private static float readFloat(ByteBuffer buf) throws IOException {
		if (buf.remaining() < 4) {
			throw new IOException("Truncated cached model float");
		}
		return buf.getFloat();
	}

	private static String readUtf(ByteBuffer buf) throws IOException {
		int len = readInt(buf);
		if (len < 0 || buf.remaining() < len) {
			throw new IOException("Truncated cached model string");
		}
		byte[] bytes = new byte[len];
		buf.get(bytes);
		return new String(bytes, StandardCharsets.UTF_8);
	}

	public int cachedCount() {
		return this.indexMap.size();
	}

	public long deferredCount() {
		return this.deferredCount.sum();
	}

	public long eagerCount() {
		return this.eagerCount.sum();
	}

	public long lazyBakes() {
		return this.lazyBakes.sum();
	}

	public long binaryCacheHits() {
		return this.binaryCacheHits.sum();
	}

	public long reconstructSuccesses() {
		return this.reconstructSuccesses.sum();
	}

	public long reconstructFailures() {
		return this.reconstructFailures.sum();
	}

	public long serializedCount() {
		return this.serializedCount.sum();
	}

	public String formatStats() {
		return "Layer 4 Model Stats    : eager=" + this.eagerCount.sum()
			+ ", deferred=" + this.deferredCount.sum()
			+ ", lazyBakes=" + this.lazyBakes.sum()
			+ ", cacheHits=" + this.binaryCacheHits.sum()
			+ ", reconstructed=" + this.reconstructSuccesses.sum()
			+ ", reconFailed=" + this.reconstructFailures.sum()
			+ ", cached=" + this.indexMap.size()
			+ ", serialized=" + this.serializedCount.sum();
	}

	@Override
	public void close() {
		if (!this.closed.compareAndSet(false, true)) {
			return;
		}
		synchronized (this.flushLock) {
			if (this.scheduledFlush != null) {
				this.scheduledFlush.cancel(false);
				this.scheduledFlush = null;
			}
		}
		flushNow();
		this.writerExecutor.shutdownNow();
		this.mappedFile = null;
		this.indexMap = Map.of();
		this.cacheManager.closeMapping(ArenaCacheManager.MODEL_CACHE_FILE);
	}

	private record IndexEntry(int uncompressedLength, int compressedLength, long absoluteDataOffset) {
	}

	private record EncodedBlob(int uncompressedLength, byte[] compressed) {
	}
}
