package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import java.util.List;
import net.minecraft.core.IdMapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(IdMapper.class)
public interface IdMapperAccessor {
	@Accessor("tToId")
	Reference2IntMap<?> warpthread$ids();

	@Accessor("idToT")
	List<?> warpthread$things();
}
