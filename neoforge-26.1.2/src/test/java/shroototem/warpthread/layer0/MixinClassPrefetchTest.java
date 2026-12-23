package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.service.IClassBytecodeProvider;

class MixinClassPrefetchTest {
	@TempDir
	Path tempDir;

	private static final class Provider implements IClassBytecodeProvider {
		final AtomicInteger reads = new AtomicInteger();

		@Override
		public ClassNode getClassNode(String name) throws ClassNotFoundException {
			return getClassNode(name, true, 0);
		}

		@Override
		public ClassNode getClassNode(String name, boolean runTransformers) throws ClassNotFoundException {
			return getClassNode(name, runTransformers, 0);
		}

		@Override
		public ClassNode getClassNode(String name, boolean runTransformers, int readerFlags) throws ClassNotFoundException {
			this.reads.incrementAndGet();
			if (name.contains("Missing")) {
				throw new ClassNotFoundException(name);
			}
			ClassNode node = new ClassNode();
			node.name = name.replace('.', '/');
			return node;
		}
	}

	@Test
	void handsOutEveryClassOnceAndRemembersWhatWasAskedFor() throws Exception {
		Provider provider = new Provider();
		MixinClassPrefetch prefetch = new MixinClassPrefetch(provider);
		prefetch.start(List.of("0 a/First", "0 a/Missing", "garbage", "0 a/Unused"), 4);
		for (int i = 0; i < 200 && provider.reads.get() < 3; i++) {
			Thread.sleep(10L);
		}
		assertEquals(3, provider.reads.get());

		ClassNode first = prefetch.getClassNode("a.First", true, 0);
		ClassNode again = prefetch.getClassNode("a.First", true, 0);
		assertEquals("a/First", first.name);
		assertEquals("a/First", again.name);
		assertNotSame(first, again);
		assertEquals("a/New", prefetch.getClassNode("a.New", true, 0).name);
		assertThrows(ClassNotFoundException.class, () -> prefetch.getClassNode("a.Missing", true, 0));

		assertEquals(List.of("0 a/First", "0 a/New"), prefetch.requested());
		prefetch.stop();
		assertEquals("a/Unused", prefetch.getClassNode("a.Unused", true, 0).name);
	}

	@Test
	void savesAndReadsTheList() throws Exception {
		Path file = this.tempDir.resolve(MixinClassPrefetch.FILE);
		assertEquals(List.of(), MixinClassPrefetch.read(file));
		MixinClassPrefetch.write(file, List.of("0 a/First", "4 a/Second"));
		assertEquals(List.of("0 a/First", "4 a/Second"), MixinClassPrefetch.read(file));
	}
}
