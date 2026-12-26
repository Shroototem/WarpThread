package shroototem.warpthread.client.mixin;

import java.util.Collection;
import java.util.function.Consumer;
import net.minecraft.client.renderer.texture.SpriteLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.UnlessReplaced;

/** Makes the smaller copies of the textures on several threads. */
@Mixin(value = SpriteLoader.class, priority = 500)
public abstract class SpriteMipmapMixin {
	@SuppressWarnings({"rawtypes", "unchecked"})
	@Redirect(
		//? if fabric && <26.1 {
		/*method = "method_45840(Ljava/util/Map;I)V",
		*///?} else if >=1.21.5 && <26.1 {
		/*method = "lambda$stitch$3(Ljava/util/Map;I)V",
		*///?} else {
		method = "lambda$stitch$2(Ljava/util/Map;I)V",
		//?}
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Ljava/util/Collection;forEach(Ljava/util/function/Consumer;)V"
		),
		require = 0
	)
	private static void warpthread$parallelMipmapLoop(Collection values, Consumer action) {
		if (WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS) && values.size() >= 128) {
			values.parallelStream().forEach(GameLoader.each(action));
		} else {
			values.forEach(action);
		}
	}
}
