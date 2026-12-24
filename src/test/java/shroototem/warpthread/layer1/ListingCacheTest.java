package shroototem.warpthread.layer1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class ListingCacheTest {
	private static ListingCache.Listing listing(int size) {
		return new ListingCache.Listing(
			true,
			IntStream.range(0, size).mapToObj(i -> Identifier.fromNamespaceAndPath("test", "file_" + i)).toList(),
			List.of()
		);
	}

	@Test
	void keepsLargeListingsUntilStopped() {
		AtomicInteger built = new AtomicInteger();
		ListingCache cache = new ListingCache(question -> {
			built.incrementAndGet();
			return listing(question.archiveId() == 1 ? 100 : 3);
		});
		ListingCache.Question large = new ListingCache.Question(1, "test", "assets/test/", "assets/test/textures/");
		ListingCache.Question small = new ListingCache.Question(2, "test", "assets/test/", "assets/test/lang/");

		ListingCache.Listing first = cache.get(large);
		assertSame(first, cache.get(large));
		assertEquals(1, built.get());
		cache.get(small);
		cache.get(small);
		assertEquals(3, built.get());

		assertEquals(List.of(large.encode()), cache.stop());
		assertNotSame(first, cache.get(large));
	}

	@Test
	void questionsSurviveBeingSaved() {
		ListingCache.Question question = new ListingCache.Question(7, "test", "assets/test/", "assets/test/models/");
		assertEquals(question, ListingCache.Question.decode(question.encode()));
		assertNull(ListingCache.Question.decode("7\ttest\tassets/test/\tdata/other/"));
		assertNull(ListingCache.Question.decode("x\ttest\ta/\ta/b/"));
		assertNull(ListingCache.Question.decode(""));
	}
}
