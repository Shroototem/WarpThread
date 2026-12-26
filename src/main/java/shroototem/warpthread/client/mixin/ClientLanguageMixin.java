package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.io.IOException;
import java.io.InputStream;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.client.layer1.LanguagePrefetch;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(ClientLanguage.class)
public abstract class ClientLanguageMixin {
	@ModifyExpressionValue(
		//? if neoforge {
		/*method = "appendFrom(Ljava/lang/String;Ljava/util/List;Ljava/util/Map;Ljava/util/Map;)V",
		*///?} else {
		method = "appendFrom(Ljava/lang/String;Ljava/util/List;Ljava/util/Map;)V",
		//?}
		at = @At(value = UnlessReplaced.INVOKE, target = "Lnet/minecraft/server/packs/resources/Resource;open()Ljava/io/InputStream;"),
		require = 0
	)
	private static InputStream warpthread$openParsed(InputStream stream) throws IOException {
		return LanguagePrefetch.withParsed(stream);
	}
}
