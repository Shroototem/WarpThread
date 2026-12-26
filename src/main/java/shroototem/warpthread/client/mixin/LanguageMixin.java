package shroototem.warpthread.client.mixin;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.io.InputStream;
import java.io.Reader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.locale.Language;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.client.layer1.LanguagePrefetch;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(Language.class)
public abstract class LanguageMixin {
	private static final String LOAD =
		//? if neoforge {
		/*"loadFromJson(Ljava/io/InputStream;Ljava/util/function/BiConsumer;Ljava/util/function/BiConsumer;)V";
		*///?} else {
		"loadFromJson(Ljava/io/InputStream;Ljava/util/function/BiConsumer;)V";
		//?}

	@WrapOperation(
		method = LOAD,
		at = @At(value = UnlessReplaced.INVOKE, target = "Lcom/google/gson/Gson;fromJson(Ljava/io/Reader;Ljava/lang/Class;)Ljava/lang/Object;"),
		require = 0
	)
	private static Object warpthread$useParsed(
		Gson gson,
		Reader reader,
		Class<?> type,
		Operation<Object> original,
		@Local(argsOnly = true) InputStream stream
	) {
		JsonObject parsed = type == JsonObject.class && stream instanceof LanguagePrefetch.ParsedStream known ? known.take() : null;
		return parsed != null ? parsed : original.call(gson, reader, type);
	}

	@WrapOperation(
		method = LOAD,
		at = @At(value = UnlessReplaced.INVOKE, target = "Ljava/util/regex/Pattern;matcher(Ljava/lang/CharSequence;)Ljava/util/regex/Matcher;"),
		require = 0
	)
	private static Matcher warpthread$rememberText(
		Pattern pattern,
		CharSequence text,
		Operation<Matcher> original,
		@Share("text") LocalRef<String> remembered
	) {
		remembered.set(text instanceof String string ? string : null);
		return original.call(pattern, text);
	}

	/** Most texts have no placeholders, and then there is nothing to replace. */
	@WrapOperation(
		method = LOAD,
		at = @At(value = UnlessReplaced.INVOKE, target = "Ljava/util/regex/Matcher;replaceAll(Ljava/lang/String;)Ljava/lang/String;"),
		require = 0
	)
	private static String warpthread$skipPlainText(
		Matcher matcher,
		String replacement,
		Operation<String> original,
		@Share("text") LocalRef<String> remembered
	) {
		String text = remembered.get();
		return text != null && text.indexOf('%') < 0 ? text : original.call(matcher, replacement);
	}
}
