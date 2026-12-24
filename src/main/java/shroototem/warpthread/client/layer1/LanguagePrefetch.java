package shroototem.warpthread.client.layer1;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Parses the language files in the background while the textures load. The game still opens every file when
 * its turn comes, and only gets the parsed version if the content is the same. That way it does not matter if
 * a mod changes a file in the meantime.
 */
public final class LanguagePrefetch {
	private static final Map<Content, JsonObject> PARSED = new ConcurrentHashMap<>();
	private static volatile boolean active;

	private LanguagePrefetch() {
	}

	private record Content(byte[] bytes) {
		@Override
		public boolean equals(Object other) {
			return other instanceof Content content && Arrays.equals(this.bytes, content.bytes);
		}

		@Override
		public int hashCode() {
			return Arrays.hashCode(this.bytes);
		}
	}

	/** The content of a language file, along with its parsed version if there is one. */
	public static final class ParsedStream extends ByteArrayInputStream {
		private JsonObject parsed;

		private ParsedStream(byte[] bytes, JsonObject parsed) {
			super(bytes);
			this.parsed = parsed;
		}

		/** Can be taken once, and only while nothing has been read from the stream. */
		public JsonObject take() {
			JsonObject result = this.pos == 0 ? this.parsed : null;
			this.parsed = null;
			return result;
		}
	}

	public static void start(ResourceManager resources, Collection<String> languages) {
		active = true;
		Thread worker = new Thread(() -> {
			Gson gson = new Gson();
			for (String language : languages) {
				for (String namespace : resources.getNamespaces()) {
					if (!active) {
						return;
					}
					try {
						for (Resource resource : resources.getResourceStack(Identifier.fromNamespaceAndPath(namespace, "lang/" + language + ".json"))) {
							parse(resource, gson);
						}
					} catch (IOException | RuntimeException | LinkageError _) {
						// The game reads this one itself and reports what is wrong.
					}
				}
			}
		}, "WarpThread-Languages");
		worker.setDaemon(true);
		worker.setPriority(Thread.NORM_PRIORITY - 1);
		worker.start();
	}

	private static void parse(Resource resource, Gson gson) throws IOException {
		byte[] bytes;
		try (InputStream stream = resource.open()) {
			bytes = stream.readAllBytes();
		}
		JsonObject parsed = parse(bytes, gson);
		if (parsed != null && active) {
			PARSED.put(new Content(bytes), parsed);
		}
	}

	static JsonObject parse(byte[] bytes, Gson gson) {
		return gson.fromJson(new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8), JsonObject.class);
	}

	public static InputStream withParsed(InputStream stream) throws IOException {
		if (!active) {
			return stream;
		}
		try (stream) {
			byte[] bytes = stream.readAllBytes();
			return new ParsedStream(bytes, PARSED.remove(new Content(bytes)));
		}
	}

	public static void stop() {
		active = false;
		PARSED.clear();
	}
}
