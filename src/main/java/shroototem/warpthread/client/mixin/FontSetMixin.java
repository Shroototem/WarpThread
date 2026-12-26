package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.UnbakedGlyph;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntList;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.client.gui.font.providers.BitmapProvider;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * Selects active font providers without allocating a 65,000-entry codepoint set on the render thread, and defers
 * building {@code glyphsByWidth} (used only for obfuscated {@code §k} text) until the first random glyph is requested.
 */
@Mixin(value = FontSet.class, priority = 500)
public abstract class FontSetMixin {
	@Shadow
	private List<GlyphProvider> activeProviders;

	@Shadow
	@Final
	private Int2ObjectMap<IntList> glyphsByWidth;

	@Unique
	private static volatile Boolean warpthread$ours;

	@Unique
	private boolean warpthread$widthsPending;

	@Inject(method = "resetTextures", at = @At("HEAD"), require = 0)
	private void warpthread$clearPendingWidths(CallbackInfo ci) {
		this.warpthread$widthsPending = false;
	}

	@Inject(method = "selectProviders", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$fastSelectProviders(
		List<GlyphProvider.Conditional> allProviders,
		Set<FontOption> options,
		CallbackInfoReturnable<List<GlyphProvider>> cir
	) {
		if (!warpthread$isOurs()) {
			return;
		}
		List<GlyphProvider> candidates = new ArrayList<>(allProviders.size());
		for (int i = 0; i < allProviders.size(); i++) {
			GlyphProvider.Conditional conditional = allProviders.get(i);
			if (conditional.filter().apply(options)) {
				candidates.add(conditional.provider());
			}
		}
		List<GlyphProvider> used = new ArrayList<>(candidates.size());
		for (int i = 0; i < candidates.size(); i++) {
			GlyphProvider candidate = candidates.get(i);
			if (warpthread$hasUnshadowedGlyph(candidate, candidates, i)) {
				used.add(candidate);
			}
		}
		this.warpthread$widthsPending = true;
		cir.setReturnValue(used);
	}

	@Inject(method = "getRandomGlyph", at = @At("HEAD"), require = 0)
	private void warpthread$ensureGlyphsByWidth(RandomSource random, int width, CallbackInfoReturnable<BakedGlyph> cir) {
		if (!this.warpthread$widthsPending) {
			return;
		}
		this.warpthread$widthsPending = false;
		List<GlyphProvider> providers = this.activeProviders;
		for (int i = 0; i < providers.size(); i++) {
			GlyphProvider provider = providers.get(i);
			CodepointMap<?> map = warpthread$codepointMap(provider);
			if (map != null) {
				CodepointMapAccessor accessor = (CodepointMapAccessor) (Object) map;
				Object[] empty = accessor.warpthread$getEmpty();
				Object[][] blocks = accessor.warpthread$getBlockMap();
				for (int b = 0; b < blocks.length; b++) {
					Object[] block = blocks[b];
					if (block == empty) {
						continue;
					}
					int base = b << 8;
					for (int j = 0; j < block.length; j++) {
						if (block[j] != null) {
							warpthread$recordWidth(provider, providers, i, base | j);
						}
					}
				}
			} else {
				IntIterator it = provider.getSupportedGlyphs().intIterator();
				while (it.hasNext()) {
					warpthread$recordWidth(provider, providers, i, it.nextInt());
				}
			}
		}
	}

	@Unique
	private void warpthread$recordWidth(GlyphProvider provider, List<GlyphProvider> providers, int index, int codepoint) {
		if (warpthread$isShadowed(providers, index, codepoint)) {
			return;
		}
		UnbakedGlyph glyph = provider.getGlyph(codepoint);
		if (glyph == null || glyph.info() == SpecialGlyphs.MISSING) {
			return;
		}
		int w = Mth.ceil(glyph.info().getAdvance(false));
		IntList list = this.glyphsByWidth.get(w);
		if (list == null) {
			list = new IntArrayList();
			this.glyphsByWidth.put(w, list);
		}
		list.add(codepoint);
	}

	@Unique
	private static boolean warpthread$hasUnshadowedGlyph(GlyphProvider provider, List<GlyphProvider> candidates, int index) {
		CodepointMap<?> map = warpthread$codepointMap(provider);
		if (map != null) {
			CodepointMapAccessor accessor = (CodepointMapAccessor) (Object) map;
			Object[] empty = accessor.warpthread$getEmpty();
			Object[][] blocks = accessor.warpthread$getBlockMap();
			for (int b = 0; b < blocks.length; b++) {
				Object[] block = blocks[b];
				if (block == empty) {
					continue;
				}
				int base = b << 8;
				for (int j = 0; j < block.length; j++) {
					if (block[j] != null) {
						int cp = base | j;
						if (provider.getGlyph(cp) != null && !warpthread$isShadowed(candidates, index, cp)) {
							return true;
						}
					}
				}
			}
			return false;
		}
		IntIterator it = provider.getSupportedGlyphs().intIterator();
		while (it.hasNext()) {
			int cp = it.nextInt();
			if (provider.getGlyph(cp) != null && !warpthread$isShadowed(candidates, index, cp)) {
				return true;
			}
		}
		return false;
	}

	@Unique
	private static boolean warpthread$isShadowed(List<GlyphProvider> candidates, int index, int codepoint) {
		for (int k = 0; k < index; k++) {
			if (candidates.get(k).getGlyph(codepoint) != null) {
				return true;
			}
		}
		return false;
	}

	@Unique
	private static CodepointMap<?> warpthread$codepointMap(GlyphProvider provider) {
		Class<?> type = provider.getClass();
		if (type == UnihexProvider.class) {
			return ((UnihexProviderAccessor) provider).warpthread$getGlyphs();
		}
		if (type == BitmapProvider.class) {
			return ((BitmapProviderAccessor) provider).warpthread$getGlyphs();
		}
		return null;
	}

	@Unique
	private static boolean warpthread$isOurs() {
		Boolean ours = warpthread$ours;
		if (ours == null) {
			ours = MixinNeighbours.changing(FontSet.class).isEmpty();
			warpthread$ours = ours;
		}
		return ours;
	}
}
