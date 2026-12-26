package shroototem.warpthread.layer5;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.slf4j.Logger;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.AtomicFileIO;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.Lz4BlockCodec;
import shroototem.warpthread.layer0.MappedCacheFile;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class PostMixinBytecodeCache implements AutoCloseable {
	private static final int INDEX_HEADER_SIZE = 12;
	private static final int RECORD_SIZE = 32;
	private static final long MAX_UNCOMPRESSED_TOTAL_BYTES = 96L * 1024L * 1024L;
	private static final int MAX_PENDING_ASYNC_RECORDS = 4096;
	private static final int MAX_THREAD_SCRATCH_BYTES = 256 * 1024;
	private static final ThreadLocal<byte[]> LOOKUP_SCRATCH = new ThreadLocal<>();

	private record PendingRecord(String className, byte[] preBytes, byte[] postBytes) {
	}

	private final ArenaCacheManager cacheManager;
	private final ModpackFingerprint combinedFingerprint;
	private final Set<String> excludedTargets;
	private final Set<String> excludedPackages;
	private final Logger logger;

	private volatile MappedCacheFile mappedFile;
	private volatile Map<String, CacheRecord> indexMap = Map.of();
	private final ConcurrentHashMap<String, RecordedEntry> recordedEntries = new ConcurrentHashMap<>();
	private final ConcurrentLinkedQueue<PendingRecord> pendingQueue = new ConcurrentLinkedQueue<>();
	private final AtomicInteger pendingCount = new AtomicInteger(0);
	private final AtomicBoolean recorderStarted = new AtomicBoolean(false);
	private volatile boolean stopRecording = false;
	private volatile Thread recorderThread;
	private final AtomicLong recordedUncompressedBytes = new AtomicLong(0L);
	private final AtomicBoolean dirty = new AtomicBoolean(false);
	private final AtomicBoolean closed = new AtomicBoolean(false);

	private final LongAdder cacheHits = new LongAdder();
	private final LongAdder cacheMisses = new LongAdder();
	private final LongAdder excludedSkips = new LongAdder();
	private final LongAdder untouchedSkips = new LongAdder();

	public PostMixinBytecodeCache(
		ArenaCacheManager cacheManager,
		ModpackFingerprint combinedFingerprint,
		Set<String> excludedTargets,
		Logger logger
	) {
		this(cacheManager, combinedFingerprint, excludedTargets, Set.of(), logger);
	}

	public PostMixinBytecodeCache(
		ArenaCacheManager cacheManager,
		ModpackFingerprint combinedFingerprint,
		Set<String> excludedTargets,
		Set<String> excludedPackages,
		Logger logger
	) {
		this.cacheManager = cacheManager;
		this.combinedFingerprint = combinedFingerprint;
		this.excludedTargets = normalizeTargets(excludedTargets);
		this.excludedPackages = normalizePackagePrefixes(excludedPackages);
		this.logger = logger;
	}

	private static Set<String> normalizeTargets(Set<String> raw) {
		if (raw == null || raw.isEmpty()) {
			return Set.of();
		}
		Set<String> out = new HashSet<>(raw.size());
		for (String target : raw) {
			if (target != null && !target.isBlank()) {
				out.add(target.replace('/', '.'));
			}
		}
		return Set.copyOf(out);
	}

	private static Set<String> normalizePackagePrefixes(Set<String> raw) {
		if (raw == null || raw.isEmpty()) {
			return Set.of();
		}
		Set<String> out = new HashSet<>(raw.size());
		for (String pkg : raw) {
			if (pkg != null && !pkg.isBlank()) {
				String dot = pkg.replace('/', '.');
				while (dot.endsWith(".")) {
					dot = dot.substring(0, dot.length() - 1);
				}
				if (!dot.isEmpty()) {
					out.add(dot);
				}
			}
		}
		return Set.copyOf(out);
	}

	public boolean tryLoad() {
		if (!Files.isRegularFile(this.cacheManager.resolve(ArenaCacheManager.BYTECODE_CACHE_FILE))) {
			return false;
		}
		try {
			MappedCacheFile mapped = this.cacheManager.openMapped(ArenaCacheManager.BYTECODE_CACHE_FILE);
			Map<String, CacheRecord> parsed = mapped.withBytes(seg -> {
				try {
					BinaryHeader header = BinaryHeader.readFrom(seg);
					header.validate(
						BinaryHeader.BYTECODE_CACHE_MAGIC,
						BinaryHeader.CURRENT_SCHEMA_VERSION,
						this.combinedFingerprint,
						mapped.byteSize(),
						seg
					);
					long payloadBase = BinaryHeader.SIZE;
					if (header.payloadSize() < INDEX_HEADER_SIZE) {
						return null;
					}
					int count = seg.getInt(payloadBase);
					int poolRelOffset = seg.getInt(payloadBase + 4L);
					int poolSize = seg.getInt(payloadBase + 8L);
					if (count < 0 || poolRelOffset < 0 || poolSize < 0) {
						return null;
					}
					long expectedPoolOff = INDEX_HEADER_SIZE + (long) count * RECORD_SIZE;
					if (poolRelOffset != expectedPoolOff || expectedPoolOff + poolSize > header.payloadSize()) {
						return null;
					}
					long dataBlobBase = expectedPoolOff + poolSize;
					long dataBlobMax = header.payloadSize();

					Map<String, CacheRecord> map = new HashMap<>(Math.max(16, count * 2));
					for (int i = 0; i < count; i++) {
						long rowOff = payloadBase + INDEX_HEADER_SIZE + (long) i * RECORD_SIZE;
						int nameOff = seg.getInt(rowOff);
						int nameLen = seg.getInt(rowOff + 4L);
						int inputLen = seg.getInt(rowOff + 8L);
						int inputCrc = seg.getInt(rowOff + 12L);
						int uncompLen = seg.getInt(rowOff + 16L);
						int compLen = seg.getInt(rowOff + 20L);
						long dataOff = Integer.toUnsignedLong(seg.getInt(rowOff + 24L));
						if (nameOff < 0 || nameLen < 0 || nameOff > poolSize - nameLen
							|| uncompLen < 4 || compLen < 0
							|| dataOff < dataBlobBase || dataOff + compLen > dataBlobMax) {
							return null;
						}
						byte[] nameBytes = new byte[nameLen];
						seg.copy(payloadBase + poolRelOffset + nameOff, nameBytes, 0, nameLen);
						String className = new String(nameBytes, StandardCharsets.UTF_8);
						map.put(className, new CacheRecord(inputLen, inputCrc, uncompLen, compLen, payloadBase + dataOff));
					}
					return map;
				} catch (IOException ignored) {
					return null;
				}
			});
			if (parsed == null) {
				this.cacheManager.closeMapping(ArenaCacheManager.BYTECODE_CACHE_FILE);
				return false;
			}
			this.mappedFile = mapped;
			this.indexMap = parsed;
			return true;
		} catch (IOException ignored) {
			this.cacheManager.closeMapping(ArenaCacheManager.BYTECODE_CACHE_FILE);
			return false;
		}
	}

	public boolean isExcluded(String className) {
		if (className == null) {
			return true;
		}
		String normalized = className.replace('/', '.');
		if (this.excludedTargets.contains(normalized)) {
			return true;
		}
		if (this.excludedPackages.isEmpty()) {
			return false;
		}
		int dot = normalized.lastIndexOf('.');
		while (dot > 0) {
			if (this.excludedPackages.contains(normalized.substring(0, dot))) {
				return true;
			}
			dot = normalized.lastIndexOf('.', dot - 1);
		}
		return false;
	}

	public byte[] lookup(String className, byte[] preMixinBytes) {
		if (this.closed.get() || className == null || preMixinBytes == null) {
			return null;
		}
		Map<String, CacheRecord> index = this.indexMap;
		if (index.isEmpty()) {
			return null;
		}
		MappedCacheFile mapped = this.mappedFile;
		if (mapped == null || !mapped.isOpen()) {
			return null;
		}
		String normalized = className.indexOf('/') >= 0 ? className.replace('/', '.') : className;
		CacheRecord rec = index.get(normalized);
		if (rec == null) {
			this.cacheMisses.increment();
			return null;
		}
		if (isExcluded(normalized)) {
			this.excludedSkips.increment();
			return null;
		}
		if (preMixinBytes.length != rec.inputLength()
			|| BinaryHeader.computeCrc32(preMixinBytes, 0, preMixinBytes.length) != rec.inputCrc32()) {
			this.cacheMisses.increment();
			return null;
		}
		try {
			int compLen = rec.compressedLength();
			byte[] comp;
			if (compLen <= MAX_THREAD_SCRATCH_BYTES) {
				comp = LOOKUP_SCRATCH.get();
				if (comp == null || comp.length < compLen) {
					int cap = compLen <= 4096 ? 4096 : Integer.highestOneBit(compLen - 1) << 1;
					comp = new byte[cap];
					LOOKUP_SCRATCH.set(comp);
				}
				mapped.copyInto(rec.absoluteDataOffset(), comp, 0, compLen);
			} else {
				comp = mapped.copyBytes(rec.absoluteDataOffset(), compLen);
			}
			byte[] out = Lz4BlockCodec.decompress(comp, 0, compLen, rec.uncompressedLength());
			if (!hasValidClassMagic(out)) {
				this.cacheMisses.increment();
				return null;
			}
			this.cacheHits.increment();
			return out;
		} catch (IOException | RuntimeException ignored) {
			this.cacheMisses.increment();
			return null;
		}
	}

	/**
	 * Queues a transformed class for background safety inspection and LZ4 compression so cold class loading
	 * does not pay ASM/compression CPU on the critical thread.
	 */
	public void recordTransformedAsync(String className, byte[] preMixinBytes, byte[] postMixinBytes) {
		if (this.closed.get() || this.stopRecording || className == null || preMixinBytes == null || postMixinBytes == null) {
			return;
		}
		if (postMixinBytes == preMixinBytes || !hasValidClassMagic(postMixinBytes)) {
			return;
		}
		String normalized = className.replace('/', '.');
		if (normalized.contains("$$")
			|| isExcluded(normalized)
			|| this.recordedEntries.containsKey(normalized)
			|| this.indexMap.containsKey(normalized)) {
			return;
		}
		if (this.recordedUncompressedBytes.get() >= MAX_UNCOMPRESSED_TOTAL_BYTES) {
			return;
		}
		if (this.pendingCount.incrementAndGet() > MAX_PENDING_ASYNC_RECORDS) {
			this.pendingCount.decrementAndGet();
			return;
		}
		this.pendingQueue.offer(new PendingRecord(normalized, preMixinBytes, postMixinBytes));
		ensureRecorderStarted();
		Thread worker = this.recorderThread;
		if (worker != null) {
			LockSupport.unpark(worker);
		}
	}

	private void ensureRecorderStarted() {
		if (!this.recorderStarted.compareAndSet(false, true)) {
			return;
		}
		Thread worker = new Thread(() -> {
			while (!this.closed.get()) {
				PendingRecord item = this.pendingQueue.poll();
				if (item != null) {
					this.pendingCount.decrementAndGet();
					try {
						recordTransformed(item.className(), item.preBytes(), item.postBytes());
					} catch (Throwable ignored) {
						// Never let background recording disrupt startup.
					}
					continue;
				}
				if (this.stopRecording) {
					break;
				}
				LockSupport.parkNanos(5_000_000L);
			}
		}, "WarpThread-BytecodeRecorder");
		worker.setDaemon(true);
		worker.setPriority(Thread.MIN_PRIORITY);
		this.recorderThread = worker;
		worker.start();
	}

	private void drainAsyncRecorder() {
		this.stopRecording = true;
		Thread worker = this.recorderThread;
		if (worker != null) {
			LockSupport.unpark(worker);
			try {
				worker.join(10_000L);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		}
		PendingRecord item;
		while (!this.closed.get() && (item = this.pendingQueue.poll()) != null) {
			this.pendingCount.decrementAndGet();
			try {
				recordTransformed(item.className(), item.preBytes(), item.postBytes());
			} catch (Throwable ignored) {
			}
		}
	}

	public void recordTransformed(String className, byte[] preMixinBytes, byte[] postMixinBytes) {
		if (this.closed.get() || className == null || preMixinBytes == null || postMixinBytes == null) {
			return;
		}
		String normalized = className.replace('/', '.');
		if (normalized.contains("$$") || isExcluded(normalized)) {
			return;
		}
		if (postMixinBytes == preMixinBytes || Arrays.equals(preMixinBytes, postMixinBytes)) {
			return;
		}
		if (!hasValidClassMagic(postMixinBytes)) {
			return;
		}
		if (!isSafeToCache(preMixinBytes, postMixinBytes)) {
			return;
		}
		if (this.recordedEntries.containsKey(normalized) || this.indexMap.containsKey(normalized)) {
			return;
		}
		long newTotal = this.recordedUncompressedBytes.addAndGet(postMixinBytes.length);
		if (newTotal > MAX_UNCOMPRESSED_TOTAL_BYTES) {
			this.recordedUncompressedBytes.addAndGet(-postMixinBytes.length);
			return;
		}
		int inputCrc = BinaryHeader.computeCrc32(preMixinBytes, 0, preMixinBytes.length);
		byte[] compressed = Lz4BlockCodec.compress(postMixinBytes);
		RecordedEntry prev = this.recordedEntries.putIfAbsent(
			normalized,
			new RecordedEntry(preMixinBytes.length, inputCrc, postMixinBytes.length, compressed)
		);
		if (prev != null) {
			this.recordedUncompressedBytes.addAndGet(-postMixinBytes.length);
		} else {
			this.dirty.set(true);
		}
	}

	public static boolean isSafeToCache(byte[] preMixinBytes, byte[] postMixinBytes) {
		if (!hasValidClassMagic(preMixinBytes) || !hasValidClassMagic(postMixinBytes)) {
			return false;
		}
		try {
			ClassMetadata preMeta = inspectClassMetadata(preMixinBytes);
			ClassMetadata postMeta = inspectClassMetadata(postMixinBytes);
			if (!java.util.Objects.equals(preMeta.nestHost(), postMeta.nestHost())) {
				return false;
			}
			if (!preMeta.nestMembers().equals(postMeta.nestMembers())) {
				return false;
			}
			for (String synthRef : postMeta.syntheticClassRefs()) {
				if (!preMeta.syntheticClassRefs().contains(synthRef)) {
					return false;
				}
			}
			for (String mangled : postMeta.sessionMangledMembers()) {
				if (!preMeta.sessionMangledMembers().contains(mangled)) {
					return false;
				}
			}
			return true;
		} catch (RuntimeException ignored) {
			return false;
		}
	}

	private static ClassMetadata inspectClassMetadata(byte[] classBytes) {
		String[] nestHost = {null};
		Set<String> nestMembers = new HashSet<>();
		Set<String> syntheticRefs = new HashSet<>();
		Set<String> sessionMangledMembers = new HashSet<>();

		ClassReader reader = new ClassReader(classBytes);
		reader.accept(new ClassVisitor(Opcodes.ASM9) {
			@Override
			public void visitNestHost(String host) {
				nestHost[0] = host;
			}

			@Override
			public void visitNestMember(String nestMember) {
				if (nestMember != null) {
					nestMembers.add(nestMember);
				}
			}

			@Override
			public void visitInnerClass(String name, String outerName, String innerName, int access) {
				recordIfSynthetic(name, syntheticRefs);
				recordIfSynthetic(outerName, syntheticRefs);
			}

			@Override
			public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
				recordIfSessionMangledMember(name, sessionMangledMembers);
				recordDescriptorTypes(descriptor, syntheticRefs);
				return null;
			}

			@Override
			public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
				recordIfSessionMangledMember(name, sessionMangledMembers);
				recordDescriptorTypes(descriptor, syntheticRefs);
				return new MethodVisitor(Opcodes.ASM9) {
					@Override
					public void visitTypeInsn(int opcode, String type) {
						recordIfSynthetic(type, syntheticRefs);
					}

					@Override
					public void visitFieldInsn(int opcode, String owner, String name, String desc) {
						recordIfSynthetic(owner, syntheticRefs);
						recordIfSessionMangledMember(name, sessionMangledMembers);
						recordDescriptorTypes(desc, syntheticRefs);
					}

					@Override
					public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean isInterface) {
						recordIfSynthetic(owner, syntheticRefs);
						recordIfSessionMangledMember(name, sessionMangledMembers);
						recordDescriptorTypes(desc, syntheticRefs);
					}

					@Override
					public void visitInvokeDynamicInsn(String name, String desc, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
						recordIfSessionMangledMember(name, sessionMangledMembers);
						recordDescriptorTypes(desc, syntheticRefs);
						if (bootstrapMethodHandle != null) {
							recordIfSynthetic(bootstrapMethodHandle.getOwner(), syntheticRefs);
							recordIfSessionMangledMember(bootstrapMethodHandle.getName(), sessionMangledMembers);
							recordDescriptorTypes(bootstrapMethodHandle.getDesc(), syntheticRefs);
						}
						for (Object arg : bootstrapMethodArguments) {
							recordConstant(arg, syntheticRefs, sessionMangledMembers);
						}
					}

					@Override
					public void visitLdcInsn(Object value) {
						recordConstant(value, syntheticRefs, sessionMangledMembers);
					}

					@Override
					public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
						recordIfSynthetic(type, syntheticRefs);
					}
				};
			}
		}, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

		return new ClassMetadata(nestHost[0], nestMembers, syntheticRefs, sessionMangledMembers);
	}

	private static void recordConstant(Object value, Set<String> syntheticRefs, Set<String> sessionMangledMembers) {
		if (value instanceof Type type) {
			recordType(type, syntheticRefs);
		} else if (value instanceof Handle handle) {
			recordIfSynthetic(handle.getOwner(), syntheticRefs);
			recordIfSessionMangledMember(handle.getName(), sessionMangledMembers);
			recordDescriptorTypes(handle.getDesc(), syntheticRefs);
		}
	}

	private static void recordDescriptorTypes(String descriptor, Set<String> syntheticRefs) {
		if (descriptor == null || descriptor.indexOf('L') < 0) {
			return;
		}
		int idx = 0;
		while ((idx = descriptor.indexOf('L', idx)) >= 0) {
			int semi = descriptor.indexOf(';', idx + 1);
			if (semi < 0) {
				break;
			}
			recordIfSynthetic(descriptor.substring(idx + 1, semi), syntheticRefs);
			idx = semi + 1;
		}
	}

	private static void recordType(Type type, Set<String> syntheticRefs) {
		if (type == null) {
			return;
		}
		switch (type.getSort()) {
			case Type.OBJECT -> recordIfSynthetic(type.getInternalName(), syntheticRefs);
			case Type.ARRAY -> recordType(type.getElementType(), syntheticRefs);
			case Type.METHOD -> recordDescriptorTypes(type.getDescriptor(), syntheticRefs);
			default -> {
			}
		}
	}

	private static void recordIfSynthetic(String internalName, Set<String> syntheticRefs) {
		if (isSyntheticOrGeneratedClass(internalName)) {
			syntheticRefs.add(internalName);
		}
	}

	private static void recordIfSessionMangledMember(String name, Set<String> sessionMangledMembers) {
		if (isSessionMangledMember(name)) {
			sessionMangledMembers.add(name);
		}
	}

	static boolean isSessionMangledMember(String name) {
		if (name == null || name.isEmpty()) {
			return false;
		}
		if (name.contains("_$md$")) {
			return true;
		}
		return name.length() >= 10
			&& (name.charAt(0) == 'm' || name.charAt(0) == 'f')
			&& name.charAt(1) == 'd'
			&& name.charAt(8) == '$'
			&& isLowerHexSlice(name, 2, 8);
	}

	static boolean isSyntheticOrGeneratedClass(String internalName) {
		if (internalName == null || internalName.isEmpty()) {
			return false;
		}
		if (internalName.contains("$$") || internalName.contains("$mixinextras$")) {
			return true;
		}
		if (internalName.contains("/mixinextras/sugar/impl/ref/generated/")) {
			return true;
		}
		if (internalName.startsWith("org/spongepowered/asm/synthetic/")
			|| internalName.contains("/spongepowered/asm/synthetic/")) {
			return true;
		}
		if (internalName.contains("$Anonymous$")) {
			return true;
		}
		int lastDollar = internalName.lastIndexOf('$');
		return lastDollar >= 0
			&& internalName.length() - (lastDollar + 1) == 32
			&& isLowerHexSlice(internalName, lastDollar + 1, internalName.length());
	}

	private static boolean isLowerHexSlice(String s, int start, int end) {
		for (int i = start; i < end; i++) {
			char c = s.charAt(i);
			boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
			if (!hex) {
				return false;
			}
		}
		return true;
	}

	private record ClassMetadata(
		String nestHost,
		Set<String> nestMembers,
		Set<String> syntheticClassRefs,
		Set<String> sessionMangledMembers
	) {
	}

	public boolean flushIfDirty() {
		if (this.closed.get() || !this.dirty.compareAndSet(true, false)) {
			return false;
		}
		try {
			// Merge any previously loaded entries with newly recorded entries before closing mapping.
			Map<String, RecordedEntry> merged = new HashMap<>(this.indexMap.size() + this.recordedEntries.size());
			MappedCacheFile existing = this.mappedFile;
			if (existing != null && existing.isOpen()) {
				for (Map.Entry<String, CacheRecord> entry : this.indexMap.entrySet()) {
					CacheRecord r = entry.getValue();
					try {
						byte[] comp = existing.copyBytes(r.absoluteDataOffset(), r.compressedLength());
						merged.put(entry.getKey(), new RecordedEntry(r.inputLength(), r.inputCrc32(), r.uncompressedLength(), comp));
					} catch (RuntimeException ignored) {
						// Drop unreadable entry.
					}
				}
			}
			merged.putAll(this.recordedEntries);

			List<Map.Entry<String, RecordedEntry>> list = new ArrayList<>(merged.entrySet());
			list.sort(Map.Entry.comparingByKey());

			ByteArrayOutputStream stringPool = new ByteArrayOutputStream(list.size() * 48);
			ByteArrayOutputStream dataBlob = new ByteArrayOutputStream(list.size() * 1024);
			int poolRelOffset = INDEX_HEADER_SIZE + list.size() * RECORD_SIZE;

			record Row(int nameOff, int nameLen, int inputLen, int inputCrc, int uncompLen, int compLen, int relDataOff) {
			}
			List<Row> rows = new ArrayList<>(list.size());
			for (Map.Entry<String, RecordedEntry> e : list) {
				byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
				int nameOff = stringPool.size();
				stringPool.write(nameBytes, 0, nameBytes.length);
				RecordedEntry re = e.getValue();
				int relDataOff = dataBlob.size();
				dataBlob.write(re.compressed(), 0, re.compressed().length);
				rows.add(new Row(nameOff, nameBytes.length, re.inputLength(), re.inputCrc32(), re.uncompressedLength(), re.compressed().length, relDataOff));
			}

			byte[] poolBytes = stringPool.toByteArray();
			byte[] blobBytes = dataBlob.toByteArray();
			int dataBaseRel = poolRelOffset + poolBytes.length;

			ByteArrayOutputStream payloadOut = new ByteArrayOutputStream(dataBaseRel + blobBytes.length);
			ByteBuffer buf = ByteBuffer.allocate(RECORD_SIZE).order(ByteOrder.LITTLE_ENDIAN);
			buf.putInt(list.size());
			buf.putInt(poolRelOffset);
			buf.putInt(poolBytes.length);
			payloadOut.write(buf.array(), 0, INDEX_HEADER_SIZE);

			for (Row row : rows) {
				buf.clear();
				buf.putInt(row.nameOff());
				buf.putInt(row.nameLen());
				buf.putInt(row.inputLen());
				buf.putInt(row.inputCrc());
				buf.putInt(row.uncompLen());
				buf.putInt(row.compLen());
				buf.putInt(dataBaseRel + row.relDataOff());
				buf.putInt(0);
				payloadOut.write(buf.array(), 0, RECORD_SIZE);
			}
			payloadOut.write(poolBytes);
			payloadOut.write(blobBytes);
			byte[] payload = payloadOut.toByteArray();
			int crc = BinaryHeader.computeCrc32(payload, 0, payload.length);
			BinaryHeader header = new BinaryHeader(
				BinaryHeader.BYTECODE_CACHE_MAGIC,
				BinaryHeader.CURRENT_SCHEMA_VERSION,
				this.combinedFingerprint.high(),
				this.combinedFingerprint.low(),
				payload.length,
				crc,
				0
			);

			// Unmap existing file deterministically before atomic replace.
			this.mappedFile = null;
			this.indexMap = Map.of();
			this.cacheManager.writeCacheFileAtomically(ArenaCacheManager.BYTECODE_CACHE_FILE, channel -> {
				ByteBuffer headerBuf = ByteBuffer.allocate(BinaryHeader.SIZE).order(ByteOrder.LITTLE_ENDIAN);
				header.writeTo(headerBuf);
				headerBuf.flip();
				AtomicFileIO.writeFully(channel, headerBuf);
				AtomicFileIO.writeFully(channel, ByteBuffer.wrap(payload));
			});
			this.logger.info("[WarpThread] Layer 5 saved bytecode_cache.bin ({} transformed classes).", list.size());
			return true;
		} catch (IOException t) {
			this.logger.warn("[WarpThread] Failed to save bytecode_cache.bin: {}", t.getMessage());
			return false;
		}
	}

	public void flushAsync() {
		if (!this.dirty.get() && this.pendingQueue.isEmpty() && !this.recorderStarted.get()) {
			return;
		}
		Thread writer = new Thread(() -> {
			drainAsyncRecorder();
			flushIfDirty();
		}, "WarpThread-BytecodeCacheWriter");
		writer.setDaemon(true);
		writer.setPriority(Thread.MIN_PRIORITY);
		writer.start();
	}

	public static boolean hasValidClassMagic(byte[] bytes) {
		return bytes != null
			&& bytes.length >= 4
			&& bytes[0] == (byte) 0xCA
			&& bytes[1] == (byte) 0xFE
			&& bytes[2] == (byte) 0xBA
			&& bytes[3] == (byte) 0xBE;
	}

	public long cacheHits() {
		return this.cacheHits.sum();
	}

	public long cacheMisses() {
		return this.cacheMisses.sum();
	}

	public void recordUntouchedSkip() {
		this.untouchedSkips.increment();
	}

	public long untouchedSkips() {
		return this.untouchedSkips.sum();
	}

	public Set<String> cachedClassNames() {
		return Set.copyOf(this.indexMap.keySet());
	}

	public int cachedCount() {
		return this.indexMap.size();
	}

	public int recordedCount() {
		return this.recordedEntries.size();
	}

	public String formatStats() {
		return "Layer 5 Bytecode Stats : cached=" + this.indexMap.size()
			+ ", hits=" + this.cacheHits.sum()
			+ ", misses=" + this.cacheMisses.sum()
			+ ", untouchedSkips=" + this.untouchedSkips.sum()
			+ ", recorded=" + this.recordedEntries.size()
			+ ", excludedSkips=" + this.excludedSkips.sum();
	}

	@Override
	public void close() {
		this.closed.set(true);
		this.stopRecording = true;
		this.pendingQueue.clear();
		Thread worker = this.recorderThread;
		if (worker != null) {
			LockSupport.unpark(worker);
		}
		this.mappedFile = null;
		this.indexMap = Map.of();
		this.cacheManager.closeMapping(ArenaCacheManager.BYTECODE_CACHE_FILE);
	}

	private record CacheRecord(int inputLength, int inputCrc32, int uncompressedLength, int compressedLength, long absoluteDataOffset) {
	}

	private record RecordedEntry(int inputLength, int inputCrc32, int uncompressedLength, byte[] compressed) {
	}
}
