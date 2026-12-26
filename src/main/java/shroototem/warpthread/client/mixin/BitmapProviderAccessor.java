package shroototem.warpthread.client.mixin;

import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.providers.BitmapProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BitmapProvider.class)
public interface BitmapProviderAccessor {
	@Accessor("glyphs")
	CodepointMap<?> warpthread$getGlyphs();
}
