package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.SpaceProvider;
import java.util.List;
import net.minecraft.client.gui.font.AllMissingGlyphProvider;
import net.minecraft.client.gui.font.FontManager;
import net.minecraft.client.gui.font.providers.BitmapProvider;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * {@link FontManager#finalizeProviderLoading} walks every supported codepoint across all providers only to warm up
 * lazy providers such as TrueType fonts. Built-in table providers already have every glyph in memory and do nothing
 * on {@code getGlyph}, so when a font uses only those we skip scanning 65,000+ codepoints.
 */
@Mixin(value = FontManager.class, priority = 500)
public abstract class FontManagerMixin {
	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "finalizeProviderLoading", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$skipPureProviderFinalization(
		List<GlyphProvider.Conditional> providers,
		GlyphProvider.Conditional fallback,
		CallbackInfo ci
	) {
		if (!warpthread$isOurs()) {
			return;
		}
		if (!warpthread$isPure(fallback.provider())) {
			return;
		}
		for (int i = 0; i < providers.size(); i++) {
			if (!warpthread$isPure(providers.get(i).provider())) {
				return;
			}
		}
		providers.add(0, fallback);
		ci.cancel();
	}

	@Unique
	private static boolean warpthread$isPure(GlyphProvider provider) {
		if (provider == null) {
			return false;
		}
		Class<?> type = provider.getClass();
		return type == UnihexProvider.class
			|| type == BitmapProvider.class
			|| type == SpaceProvider.class
			|| type == AllMissingGlyphProvider.class;
	}

	@Unique
	private static boolean warpthread$isOurs() {
		Boolean ours = warpthread$ours;
		if (ours == null) {
			ours = MixinNeighbours.changing(FontManager.class).isEmpty();
			warpthread$ours = ours;
		}
		return ours;
	}
}
