package shroototem.warpthread.layer5;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.ModpackFingerprint;

class PostMixinBytecodeCacheSharedTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(PostMixinBytecodeCacheSharedTest.class);
	private static final ModpackFingerprint FP = new ModpackFingerprint(0x1122334455667788L, 0x99AABBCCDDEEFF00L);

	@TempDir
	Path tempDir;

	@Test
	void asyncRecordFlushAndReloadRoundTripsCleanly() throws Exception {
		byte[] pre = buildSimpleClass("com/example/Alpha", false);
		byte[] post = buildSimpleClass("com/example/Alpha", true);

		try (ArenaCacheManager mgr1 = new ArenaCacheManager(this.tempDir);
			PostMixinBytecodeCache cache1 = new PostMixinBytecodeCache(mgr1, FP, Set.of(), Set.of(), LOGGER)) {
			assertFalse(cache1.tryLoad());
			cache1.recordTransformedAsync("com.example.Alpha", pre, post);
			cache1.flushAsync();
			long deadline = System.nanoTime() + 5_000_000_000L;
			while (System.nanoTime() < deadline && !java.nio.file.Files.isRegularFile(mgr1.resolve(ArenaCacheManager.BYTECODE_CACHE_FILE))) {
				Thread.sleep(10);
			}
			assertTrue(java.nio.file.Files.isRegularFile(mgr1.resolve(ArenaCacheManager.BYTECODE_CACHE_FILE)));
		}

		try (ArenaCacheManager mgr2 = new ArenaCacheManager(this.tempDir);
			PostMixinBytecodeCache cache2 = new PostMixinBytecodeCache(mgr2, FP, Set.of(), Set.of(), LOGGER)) {
			assertTrue(cache2.tryLoad());
			assertEquals(1, cache2.cachedCount());
			byte[] hit = cache2.lookup("com.example.Alpha", pre);
			assertArrayEquals(post, hit);
			assertNull(cache2.lookup("com.example.Alpha", post));
			assertEquals(1L, cache2.cacheHits());
			assertEquals(1L, cache2.cacheMisses());
		}
	}

	private static byte[] buildSimpleClass(String internalName, boolean addMethod) {
		ClassWriter cw = new ClassWriter(0);
		cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
		MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
		init.visitCode();
		init.visitVarInsn(Opcodes.ALOAD, 0);
		init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
		init.visitInsn(Opcodes.RETURN);
		init.visitMaxs(1, 1);
		init.visitEnd();
		if (addMethod) {
			MethodVisitor m = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "added", "()I", null, null);
			m.visitCode();
			m.visitInsn(Opcodes.ICONST_1);
			m.visitInsn(Opcodes.IRETURN);
			m.visitMaxs(1, 0);
			m.visitEnd();
		}
		cw.visitEnd();
		return cw.toByteArray();
	}
}
