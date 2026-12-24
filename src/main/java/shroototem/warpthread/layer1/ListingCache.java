package shroototem.warpthread.layer1;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.IoSupplier;
import shroototem.warpthread.layer0.AtomicFileIO;

/**
 * Keeps the large resource listings of one start, and builds the ones an earlier start asked for ahead of
 * time. The remembered questions only decide what is worth preparing; the answers always come from the index
 * of this start.
 */
final class ListingCache {
	/** Smaller listings are as quick to build as to look up. */
	private static final int WORTH_KEEPING = 32;
	private static final int MAX_QUESTIONS = 20_000;
	private static final char SEPARATOR = '\t';

	record Question(int archiveId, String namespace, String namespacePrefix, String searchPrefix) {
		String encode() {
			return this.archiveId + "\t" + this.namespace + SEPARATOR + this.namespacePrefix + SEPARATOR + this.searchPrefix;
		}

		static Question decode(String line) {
			String[] parts = line.split("\t", -1);
			if (parts.length != 4 || !parts[3].startsWith(parts[2])) {
				return null;
			}
			try {
				return new Question(Integer.parseInt(parts[0]), parts[1], parts[2], parts[3]);
			} catch (NumberFormatException ignored) {
				return null;
			}
		}
	}

	/** @param readable false if some entry can only be read by the game itself */
	record Listing(boolean readable, List<Identifier> ids, List<IoSupplier<InputStream>> suppliers) {
	}

	@FunctionalInterface
	interface Builder {
		Listing build(Question question);
	}

	private final Builder builder;
	private final ConcurrentHashMap<Question, Listing> listings = new ConcurrentHashMap<>();
	private final Queue<Question> asked = new ConcurrentLinkedQueue<>();
	private volatile boolean active = true;

	ListingCache(Builder builder) {
		this.builder = builder;
	}

	Listing get(Question question) {
		if (!this.active) {
			return this.builder.build(question);
		}
		Listing listing = this.listings.get(question);
		if (listing == null) {
			listing = this.builder.build(question);
			if (listing.ids().size() < WORTH_KEEPING) {
				return listing;
			}
			this.listings.putIfAbsent(question, listing);
		}
		this.asked.add(question);
		return listing;
	}

	void prepare(List<String> questions, int workers) {
		AtomicInteger cursor = new AtomicInteger();
		for (int i = 0; i < workers && !questions.isEmpty(); i++) {
			Thread worker = new Thread(() -> {
				for (int q = cursor.getAndIncrement(); q < questions.size() && this.active; q = cursor.getAndIncrement()) {
					try {
						Question question = Question.decode(questions.get(q));
						if (question != null && !this.listings.containsKey(question)) {
							this.listings.putIfAbsent(question, this.builder.build(question));
						}
					} catch (RuntimeException ignored) {
						// The index was closed, or whoever asks for it gets the same error.
					}
				}
			}, "WarpThread-Listings-" + (i + 1));
			worker.setDaemon(true);
			worker.setPriority(Thread.NORM_PRIORITY - 1);
			worker.start();
		}
	}

	/** Lets go of all listings. From here on every question is answered from the index. */
	List<String> stop() {
		this.active = false;
		this.listings.clear();
		Set<Question> unique = new LinkedHashSet<>(this.asked);
		this.asked.clear();
		List<String> result = new ArrayList<>(unique.size());
		for (Question question : unique) {
			if (result.size() == MAX_QUESTIONS) {
				break;
			}
			result.add(question.encode());
		}
		return result;
	}

	static List<String> read(Path file) {
		try {
			return Files.isRegularFile(file) ? Files.readAllLines(file) : List.of();
		} catch (IOException | RuntimeException ignored) {
			return List.of();
		}
	}

	static void write(Path file, List<String> questions) throws IOException {
		AtomicFileIO.writeStringAtomically(file, String.join("\n", questions));
	}
}
