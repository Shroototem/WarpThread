package shroototem.warpthread.mixin;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import net.minecraft.locale.Language;
//? if neoforge {
/*import com.mojang.serialization.JsonOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
*///?}
import net.minecraft.util.GsonHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * Streams language JSON files directly with {@link JsonReader} instead of building a full {@code JsonObject}
 * DOM tree, and skips the {@code UNSUPPORTED_FORMAT_PATTERN} regex pass on the ~98% of translation strings
 * that contain no {@code '%'} character.
 */
@Mixin(value = Language.class, priority = 500)
public abstract class LanguageMixin {
	@Shadow
	@Final
	private static Pattern UNSUPPORTED_FORMAT_PATTERN;

	@Unique
	private static volatile Boolean warpthread$canStream;

	@Unique
	private static boolean warpthread$allowed() {
		Boolean ok = warpthread$canStream;
		if (ok == null) {
			ok = MixinNeighbours.changing(Language.class).isEmpty();
			warpthread$canStream = ok;
		}
		return ok;
	}

	@Unique
	private static String warpthread$normalizeFormat(String value) {
		return value.indexOf('%') >= 0
			? UNSUPPORTED_FORMAT_PATTERN.matcher(value).replaceAll("%$1s")
			: value;
	}

	//? if neoforge {
	/*@Inject(
		method = "loadFromJson(Ljava/io/InputStream;Ljava/util/function/BiConsumer;Ljava/util/function/BiConsumer;)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private static void warpthread$streamLoadFromJson(
		InputStream stream,
		BiConsumer<String, String> output,
		BiConsumer<String, Component> componentOutput,
		CallbackInfo ci
	) {
		if (!warpthread$allowed()) {
			return;
		}
		try {
			JsonReader reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
			reader.setLenient(true);
			if (reader.peek() == JsonToken.NULL) {
				throw new NullPointerException("Language JSON root is null");
			}
			reader.beginObject();
			while (reader.hasNext()) {
				String key = reader.nextName();
				JsonToken tok = reader.peek();
				if (tok == JsonToken.STRING) {
					output.accept(key, warpthread$normalizeFormat(reader.nextString()));
				} else if (tok == JsonToken.BEGIN_OBJECT || tok == JsonToken.BEGIN_ARRAY) {
					JsonElement el = JsonParser.parseReader(reader);
					Component comp = ComponentSerialization.CODEC.parse(JsonOps.INSTANCE, el)
						.getOrThrow(err -> new JsonParseException("Error parsing component for key '" + key + "': " + err));
					output.accept(key, comp.getString());
					componentOutput.accept(key, comp);
				} else {
					JsonElement el = JsonParser.parseReader(reader);
					String str = GsonHelper.convertToString(el, key);
					output.accept(key, warpthread$normalizeFormat(str));
				}
			}
			reader.endObject();
			ci.cancel();
		} catch (IOException e) {
			throw new JsonParseException(e);
		}
	}
	*///?} else {
	@Inject(
		method = "loadFromJson(Ljava/io/InputStream;Ljava/util/function/BiConsumer;)V",
		at = @At("HEAD"),
		cancellable = true,
		require = 0
	)
	private static void warpthread$streamLoadFromJson(
		InputStream stream,
		BiConsumer<String, String> output,
		CallbackInfo ci
	) {
		if (!warpthread$allowed()) {
			return;
		}
		try {
			JsonReader reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
			reader.setLenient(true);
			if (reader.peek() == JsonToken.NULL) {
				throw new NullPointerException("Language JSON root is null");
			}
			reader.beginObject();
			while (reader.hasNext()) {
				String key = reader.nextName();
				if (reader.peek() == JsonToken.STRING) {
					output.accept(key, warpthread$normalizeFormat(reader.nextString()));
				} else {
					JsonElement el = JsonParser.parseReader(reader);
					String str = GsonHelper.convertToString(el, key);
					output.accept(key, warpthread$normalizeFormat(str));
				}
			}
			reader.endObject();
			ci.cancel();
		} catch (IOException e) {
			throw new JsonParseException(e);
		}
	}
	//?}
}
