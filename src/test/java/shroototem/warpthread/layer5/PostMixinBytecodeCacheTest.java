package shroototem.warpthread.layer5;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;

class PostMixinBytecodeCacheTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(PostMixinBytecodeCacheTest.class);
	private static final ModpackFingerprint BASE_FP = new ModpackFingerprint(0x1111L, 0x2222L);

	@TempDir
	Path tempDir;

	@Test
	void mixinConfigHashChangesWhenConfigTargetsOrPriorityChange() {
		MixinConfigHasher.MixinConfigSnapshot a = new MixinConfigHasher.MixinConfigSnapshot(
			"mod.mixins.json", "mod", "com.mod.mixin", 1000, true, "", List.of("net.minecraft.Foo")
		);
		MixinConfigHasher.MixinConfigSnapshot b = new MixinConfigHasher.MixinConfigSnapshot(
			"mod.mixins.json", "mod", "com.mod.mixin", 1001, true, "", List.of("net.minecraft.Foo")
		);
		ModpackFingerprint h1 = MixinConfigHasher.computeCombinedFingerprint(BASE_FP, List.of(a));
		ModpackFingerprint h2 = MixinConfigHasher.computeCombinedFingerprint(BASE_FP, List.of(a));
		ModpackFingerprint h3 = MixinConfigHasher.computeCombinedFingerprint(BASE_FP, List.of(b));
		assertEquals(h1, h2);
		assertFalse(h1.equals(h3));
	}

	@Test
	void recordsHitsValidatesInputCrcBypassesExcludedAndDeletesCleanly() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		byte[] pre = buildSimpleClass("com/example/Target", 1, null, null);
		byte[] post = buildSimpleClass("com/example/Target", 2, null, null);
		byte[] modifiedPre = buildSimpleClass("com/example/Target", 3, null, null);
		byte[] invalidMagic = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};

		Set<String> excluded = Set.of("com.example.ExcludedTarget");
		LayerState state = new LayerState();

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			// Launch 1: transform and record.
			AtomicInteger launch1Calls = new AtomicInteger(0);
			IMixinTransformer mockDelegate1 = new StubTransformer((name, bytes) -> {
				launch1Calls.incrementAndGet();
				return post;
			});
			try (PostMixinBytecodeCache cache1 = new PostMixinBytecodeCache(manager, BASE_FP, excluded, LOGGER)) {
				assertFalse(cache1.tryLoad());
				WarpThreadMixinTransformer tx1 = new WarpThreadMixinTransformer(mockDelegate1, state, null, cache1);

				assertArrayEquals(post, tx1.transformClassBytes("com.example.Target", "com.example.Target", pre));
				assertArrayEquals(post, tx1.transformClassBytes("com.example.ExcludedTarget", "com.example.ExcludedTarget", pre));
				// Invalid CAFEBABE output must not be recorded.
				cache1.recordTransformed("com.example.BadMagic", pre, invalidMagic);
				assertEquals(1, cache1.recordedCount());
				assertEquals(2, launch1Calls.get());
				assertTrue(cache1.flushIfDirty());
			}

			// Launch 2: warm hit bypasses delegate; CRC mismatch & excluded target fall back to delegate.
			AtomicInteger launch2Calls = new AtomicInteger(0);
			IMixinTransformer mockDelegate2 = new StubTransformer((name, bytes) -> {
				launch2Calls.incrementAndGet();
				return post;
			});
			try (PostMixinBytecodeCache cache2 = new PostMixinBytecodeCache(manager, BASE_FP, excluded, LOGGER)) {
				assertTrue(cache2.tryLoad());
				assertEquals(1, cache2.cachedCount());
				WarpThreadMixinTransformer tx2 = new WarpThreadMixinTransformer(mockDelegate2, state, null, cache2);

				assertArrayEquals(post, tx2.transformClassBytes("com.example.Target", "com.example.Target", pre));
				assertEquals(1L, cache2.cacheHits());
				assertEquals(0, launch2Calls.get());

				// CRC mismatch must miss and fall back to delegate.
				assertNull(cache2.lookup("com.example.Target", modifiedPre));
				assertArrayEquals(post, tx2.transformClassBytes("com.example.Target", "com.example.Target", modifiedPre));
				assertEquals(1, launch2Calls.get());

				// Excluded target must always bypass cache.
				assertArrayEquals(post, tx2.transformClassBytes("com.example.ExcludedTarget", "com.example.ExcludedTarget", pre));
				assertEquals(2, launch2Calls.get());
			}

			assertTrue(manager.deleteCacheFile(ArenaCacheManager.BYTECODE_CACHE_FILE));
			assertFalse(Files.exists(manager.resolve(ArenaCacheManager.BYTECODE_CACHE_FILE)));
		}
	}

	@Test
	void normalizesSlashAndDotExclusionsForTargetsAndMixinPackages() throws IOException {
		Path cacheDir = this.tempDir.resolve("cache");
		byte[] pre = buildSimpleClass("com/example/Target", 1, null, null);
		byte[] post = buildSimpleClass("com/example/Target", 2, null, null);
		Set<String> excludedTargets = Set.of("com/example/ExcludedSlashTarget");
		Set<String> excludedPackages = Set.of("com/example/mixin");

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir);
			PostMixinBytecodeCache cache = new PostMixinBytecodeCache(manager, BASE_FP, excludedTargets, excludedPackages, LOGGER)) {
			assertTrue(cache.isExcluded("com.example.ExcludedSlashTarget"));
			assertTrue(cache.isExcluded("com/example/ExcludedSlashTarget"));
			assertTrue(cache.isExcluded("com.example.mixin.SomeMixin"));
			assertTrue(cache.isExcluded("com/example/mixin/sub/OtherMixin"));
			assertFalse(cache.isExcluded("com.example.mixinother.NormalClass"));
			assertFalse(cache.isExcluded("com.example.NormalClass"));

			cache.recordTransformed("com.example.ExcludedSlashTarget", pre, post);
			cache.recordTransformed("com/example/mixin/SomeMixin", pre, post);
			cache.recordTransformed("com/example/NormalClass", pre, post);
			assertEquals(1, cache.recordedCount());
		}
	}

	@Test
	void isSafeToCacheRejectsNestChangesAndNewSyntheticClassReferences() {
		byte[] pre = buildSimpleClass("com/example/Sample", 1, null, null);
		byte[] postMethodOnly = buildSimpleClass("com/example/Sample", 42, null, null);
		byte[] postWithNestMember = buildSimpleClass("com/example/Sample", 42, "com/example/Sample$Nested", null);
		byte[] postWithSyntheticRef = buildSimpleClass("com/example/Sample", 42, null, "foo/Bar$$mixinextras$Helper");

		assertTrue(PostMixinBytecodeCache.isSafeToCache(pre, postMethodOnly));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(pre, postWithNestMember));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(pre, postWithSyntheticRef));
	}

	@Test
	void isSafeToCacheRejectsSessionMangledMembersAndGeneratedMixinClasses() {
		byte[] pre = buildSimpleClass("com/example/Sample", 1, null, null);

		assertTrue(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", "handler$bhd000$mod$onInit", null, null)
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", "fabric_getDataHandlers$mod_$md$c1eca3$0", null, null)
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", "md1a2b3c$mod$helper$0", null, null)
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", null, "fd1a2b3c$mod$field$0", null)
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", null, null, "com/llamalad7/mixinextras/sugar/impl/ref/generated/LocalIntRefImpl")
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", null, null, "org/spongepowered/asm/synthetic/args/Args$1")
		));
		assertFalse(PostMixinBytecodeCache.isSafeToCache(
			pre, buildClassWithExtraMember("com/example/Sample", null, null, "net/minecraft/Foo$Anonymous$0123456789abcdef0123456789abcdef")
		));
	}

	@Test
	void fastPathBypassesDelegateForUntouchedClassesAndDelegatesForTargetsAndMixinPackages() throws IOException {
		Path cacheDir = this.tempDir.resolve("fastpath-cache");
		byte[] pre = buildSimpleClass("com/example/KnownTarget", 1, null, null);
		byte[] post = buildSimpleClass("com/example/KnownTarget", 99, null, null);
		byte[] untouched = buildSimpleClass("com/example/Untouched", 7, null, null);
		byte[] mixinBytes = buildSimpleClass("com/example/mixin/MyMixin", 3, null, null);
		LayerState state = new LayerState();

		try (ArenaCacheManager manager = new ArenaCacheManager(cacheDir)) {
			// Populate cache with KnownTarget first.
			try (PostMixinBytecodeCache seed = new PostMixinBytecodeCache(manager, BASE_FP, Set.of(), Set.of("com.example.mixin"), LOGGER)) {
				seed.recordTransformed("com.example.KnownTarget", pre, post);
				assertTrue(seed.flushIfDirty());
			}

			AtomicInteger delegateCalls = new AtomicInteger(0);
			IMixinTransformer delegate = new StubTransformer((name, bytes) -> {
				delegateCalls.incrementAndGet();
				return bytes;
			});

			try (PostMixinBytecodeCache cache = new PostMixinBytecodeCache(manager, BASE_FP, Set.of(), Set.of("com.example.mixin"), LOGGER)) {
				assertTrue(cache.tryLoad());
				WarpThreadMixinTransformer tx = new WarpThreadMixinTransformer(
					delegate,
					state,
					null,
					cache,
					true,
					null,
					true,
					Set.of("com.example.KnownTarget", "com.example.UncachedTarget"),
					Set.of("com.example.mixin."),
					() -> 0
				);

				// Untouched class bypasses both cache lookup and synchronized delegate completely.
				assertArrayEquals(untouched, tx.transformClassBytes("com.example.Untouched", "com.example.Untouched", untouched));
				assertEquals(0, delegateCalls.get());
				assertEquals(1L, cache.untouchedSkips());
				assertEquals(0L, cache.cacheMisses());

				// Cached known target hits cache without calling delegate.
				assertArrayEquals(post, tx.transformClassBytes("com.example.KnownTarget", "com.example.KnownTarget", pre));
				assertEquals(0, delegateCalls.get());
				assertEquals(1L, cache.cacheHits());

				// Uncached known target delegates to MixinTransformer.
				assertArrayEquals(pre, tx.transformClassBytes("com.example.UncachedTarget", "com.example.UncachedTarget", pre));
				assertEquals(1, delegateCalls.get());

				// Mixin package class always delegates to MixinTransformer.
				assertArrayEquals(mixinBytes, tx.transformClassBytes("com.example.mixin.MyMixin", "com.example.mixin.MyMixin", mixinBytes));
				assertEquals(2, delegateCalls.get());
			}
		}
	}

	private static byte[] buildClassWithExtraMember(
		String internalName,
		String extraMethodName,
		String extraFieldName,
		String helperClassCall
	) {
		ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
		cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
		if (extraFieldName != null) {
			cw.visitField(Opcodes.ACC_PRIVATE, extraFieldName, "I", null, null).visitEnd();
		}
		if (extraMethodName != null) {
			MethodVisitor extra = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, extraMethodName, "()V", null, null);
			extra.visitCode();
			extra.visitInsn(Opcodes.RETURN);
			extra.visitMaxs(0, 0);
			extra.visitEnd();
		}
		MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "value", "()I", null, null);
		mv.visitCode();
		if (helperClassCall != null) {
			mv.visitMethodInsn(Opcodes.INVOKESTATIC, helperClassCall, "noop", "()V", false);
		}
		mv.visitLdcInsn(2);
		mv.visitInsn(Opcodes.IRETURN);
		mv.visitMaxs(0, 0);
		mv.visitEnd();
		cw.visitEnd();
		return cw.toByteArray();
	}

	private static byte[] buildSimpleClass(String internalName, int returnValue, String nestMember, String helperClassCall) {
		ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
		cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
		if (nestMember != null) {
			cw.visitNestMember(nestMember);
		}
		MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "value", "()I", null, null);
		mv.visitCode();
		if (helperClassCall != null) {
			mv.visitMethodInsn(Opcodes.INVOKESTATIC, helperClassCall, "noop", "()V", false);
		}
		mv.visitLdcInsn(returnValue);
		mv.visitInsn(Opcodes.IRETURN);
		mv.visitMaxs(0, 0);
		mv.visitEnd();
		cw.visitEnd();
		return cw.toByteArray();
	}

	@FunctionalInterface
	private interface TransformFn {
		byte[] apply(String name, byte[] bytes);
	}

	private static final class StubTransformer implements IMixinTransformer {
		private final TransformFn fn;

		StubTransformer(TransformFn fn) {
			this.fn = fn;
		}

		@Override
		public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
			return this.fn.apply(name, basicClass);
		}

		@Override
		public void audit(MixinEnvironment environment) {
		}

		@Override
		public List<String> reload(String mixinClass, ClassNode classNode) {
			return List.of();
		}

		@Override
		public boolean computeFramesForClass(MixinEnvironment environment, String name, ClassNode classNode) {
			return false;
		}

		@Override
		public byte[] transformClass(MixinEnvironment environment, String name, byte[] classBytes) {
			return classBytes;
		}

		@Override
		public boolean transformClass(MixinEnvironment environment, String name, ClassNode classNode) {
			return false;
		}

		@Override
		public boolean couldTransformClass(MixinEnvironment environment, String name) {
			return false;
		}

		@Override
		public byte[] generateClass(MixinEnvironment environment, String name) {
			return null;
		}

		@Override
		public boolean generateClass(MixinEnvironment environment, String name, ClassNode classNode) {
			return false;
		}

		@Override
		public IExtensionRegistry getExtensions() {
			return null;
		}
	}
}
