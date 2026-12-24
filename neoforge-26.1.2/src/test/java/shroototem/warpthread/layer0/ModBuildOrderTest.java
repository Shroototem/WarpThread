package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModBuildOrderTest {
	@Test
	void remembersTimes(@TempDir Path folder) throws Exception {
		Path file = folder.resolve(ModBuildOrder.FILE);
		assertEquals(Map.of(), ModBuildOrder.read(file));
		Map<String, Long> times = Map.of("first", 1_000_000L, "second_mod", 25_000L);
		ModBuildOrder.write(file, times);
		assertEquals(times, ModBuildOrder.read(file));
		Files.writeString(file, "first=abc\n");
		assertEquals(Map.of(), ModBuildOrder.read(file));
	}

	@Test
	void asksForMoreClassMemoryInTime() {
		ClassMemoryHeadroom.Limit limit = new ClassMemoryHeadroom.Limit(21L, 40L);
		assertTrue(limit.isNear(40L));
		limit.raised(60L);
		assertFalse(limit.isNear(60L));
		assertFalse(limit.isNear(74L));
		assertTrue(limit.isNear(76L));
		limit.raised(10L);
		assertFalse(limit.isNear(70L));
	}
}
