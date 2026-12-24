package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;

class ClassLoadRecorderTest {
	private final Object mixinLock = new Object();
	private final ClassLoadRecorder recorder = new ClassLoadRecorder(this.mixinLock);

	private void load(String name) {
		this.recorder.onClassLoad(Type.getObjectType(name));
	}

	@Test
	void keepsTheOrderAndLeavesOutWhatMixinLoaded() {
		load("a/First");
		synchronized (this.mixinLock) {
			load("a/PluginHelper");
		}
		load("a/Second$Inner");
		load("a/First");
		this.recorder.stop();
		load("a/AfterTheTitleScreen");

		assertEquals(Optional.of(List.of("a.First", "a.Second$Inner")), this.recorder.updatedOrder(List.of(), Set.of()));
	}

	@Test
	void keepsAnEarlierListUnlessMuchChanged() {
		load("a/New");
		assertTrue(this.recorder.updatedOrder(List.of("a.Old"), Set.of()).isEmpty());

		for (int i = 0; i < 300; i++) {
			load("b/C" + i);
		}
		List<String> updated = new ArrayList<>(this.recorder.updatedOrder(List.of("a.Old"), Set.of()).orElseThrow());
		assertEquals(302, updated.size());
		assertEquals(List.of("a.Old", "a.New", "b.C0"), updated.subList(0, 3));
	}

	@Test
	void dropsAClassFromAnEarlierListOnceMixinLoadsIt() {
		synchronized (this.mixinLock) {
			load("a/PluginHelper");
		}
		assertEquals(Optional.of(List.of("a.Old")), this.recorder.updatedOrder(List.of("a.Old", "a.PluginHelper"), Set.of()));
	}

	@Test
	void forgetsClassesThatAreGone() {
		assertEquals(
			Optional.of(List.of("a.Old")),
			this.recorder.updatedOrder(List.of("a.Old", "removed.Mod"), Set.of("removed.Mod"))
		);
	}
}
