package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import java.util.List;
import net.minecraft.core.IdMapper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Avoids the redundant {@code add(null)} followed immediately by {@code set(id, value)} when appending
 * sequentially to an {@link IdMapper} (hundreds of thousands of block states during registry baking).
 */
@Mixin(value = IdMapper.class, priority = 500)
public abstract class IdMapperMixin<T> {
	@Shadow
	protected int nextId;

	@Shadow
	@Final
	protected Reference2IntMap<T> tToId;

	@Shadow
	@Final
	protected List<T> idToT;

	@Inject(method = "addMapping", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$fastSequentialAppend(T value, int id, CallbackInfo ci) {
		if (id == this.idToT.size()) {
			this.tToId.put(value, id);
			this.idToT.add(value);
			if (this.nextId <= id) {
				this.nextId = id + 1;
			}
			ci.cancel();
		}
	}
}
