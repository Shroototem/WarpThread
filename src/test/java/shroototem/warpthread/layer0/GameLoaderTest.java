package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class GameLoaderTest {
	@Test
	void givesEveryThreadTheLoaderAndTakesItBack() {
		ClassLoader mine = GameLoader.class.getClassLoader();
		ClassLoader before = Thread.currentThread().getContextClassLoader();
		ClassLoader other = new ClassLoader(null) { };
		Thread.currentThread().setContextClassLoader(other);
		try {
			ConcurrentLinkedQueue<ClassLoader> seen = new ConcurrentLinkedQueue<>();
			IntStream.range(0, 64).parallel().forEach(GameLoader.eachIndex(i -> seen.add(Thread.currentThread().getContextClassLoader())));
			assertEquals(64, seen.size());
			seen.forEach(loader -> assertSame(mine, loader));
			assertSame(mine, GameLoader.supply(() -> Thread.currentThread().getContextClassLoader()).get());
			assertEquals(List.of(2), List.of(1).stream().map(GameLoader.map((Integer i) -> i + 1)).toList());
			assertSame(other, Thread.currentThread().getContextClassLoader());
		} finally {
			Thread.currentThread().setContextClassLoader(before);
		}
	}
}
