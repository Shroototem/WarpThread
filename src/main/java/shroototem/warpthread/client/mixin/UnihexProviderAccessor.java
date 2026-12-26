package shroototem.warpthread.client.mixin;

import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(UnihexProvider.class)
public interface UnihexProviderAccessor {
	@Accessor("glyphs")
	CodepointMap<?> warpthread$getGlyphs();
}
