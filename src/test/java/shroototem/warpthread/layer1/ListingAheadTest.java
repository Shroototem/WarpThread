package shroototem.warpthread.layer1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class ListingAheadTest {
	private static final FileToIdConverter BLOCK = new FileToIdConverter("textures/block", ".png");
	private static final FileToIdConverter ITEM = new FileToIdConverter("textures/item", ".png");

	private final AtomicInteger listed = new AtomicInteger();

	private final ResourceManager manager = new ResourceManager() {
		@Override
		public Set<String> getNamespaces() {
			return Set.of("a");
		}

		@Override
		public Optional<Resource> getResource(Identifier location) {
			return Optional.empty();
		}

		@Override
		public List<Resource> getResourceStack(Identifier location) {
			return List.of();
		}

		@Override
		public Map<Identifier, Resource> listResources(String directory, Predicate<Identifier> filter) {
			listed.incrementAndGet();
			if (directory.endsWith("broken")) {
				throw new IllegalStateException();
			}
			Map<Identifier, Resource> result = new TreeMap<>();
			result.put(Ids.of("a", directory + "/x.png"), null);
			return result;
		}

		@Override
		public Map<Identifier, List<Resource>> listResourceStacks(String directory, Predicate<Identifier> filter) {
			return Map.of();
		}

		@Override
		public Stream<PackResources> listPacks() {
			return Stream.empty();
		}
	};

	@AfterEach
	void end() {
		ListingAhead.end();
	}

	@Test
	void givesEveryUseItsOwnListingOnce() {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			ListingAhead.begin(this.manager, List.of(BLOCK, ITEM, BLOCK), pool);
			Map<Identifier, Resource> first = ListingAhead.take(this.manager, BLOCK);
			first.clear();
			Map<Identifier, Resource> second = ListingAhead.take(this.manager, new FileToIdConverter("textures/block", ".png"));
			assertNotSame(first, second);
			assertEquals(BLOCK.listMatchingResources(this.manager), second);
			assertNull(ListingAhead.take(this.manager, BLOCK));
			assertNotNull(ListingAhead.take(this.manager, ITEM));
			assertEquals(3, this.listed.get());
		} finally {
			pool.shutdown();
		}
	}

	@Test
	void worksWithoutHelpersAndLeavesErrorsToTheGame() {
		FileToIdConverter broken = new FileToIdConverter("textures/broken", ".png");
		ListingAhead.begin(this.manager, List.of(BLOCK, broken), ignored -> { });
		assertNotNull(ListingAhead.take(this.manager, BLOCK));
		assertNull(ListingAhead.take(this.manager, broken));
		assertNull(ListingAhead.take(this.manager, ITEM));
	}

	@Test
	void onlyForTheSameManagerAndUntilTheEnd() {
		ListingAhead.begin(this.manager, List.of(BLOCK, ITEM), ignored -> { });
		assertNull(ListingAhead.take(ResourceManager.Empty.INSTANCE, BLOCK));
		ListingAhead.end();
		assertNull(ListingAhead.take(this.manager, BLOCK));
	}
}
