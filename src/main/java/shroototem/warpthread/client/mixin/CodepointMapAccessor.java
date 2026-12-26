package shroototem.warpthread.client.mixin;

import net.minecraft.client.gui.font.CodepointMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CodepointMap.class)
public interface CodepointMapAccessor {
	@Accessor("empty")
	Object[] warpthread$getEmpty();

	@Accessor("blockMap")
	Object[][] warpthread$getBlockMap();
}
