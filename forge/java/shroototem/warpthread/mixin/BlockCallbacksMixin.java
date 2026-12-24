package shroototem.warpthread.mixin;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.ArrayList;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.GameData;
import net.minecraftforge.registries.IForgeRegistryInternal;
import net.minecraftforge.registries.RegistryManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GameData.BlockCallbacks.class, remap = false)
public abstract class BlockCallbacksMixin {
	/** The game gives every block state a number next. Without this its map grows and moves everything again and again. */
	@Inject(
		method = "onBake(Lnet/minecraftforge/registries/IForgeRegistryInternal;Lnet/minecraftforge/registries/RegistryManager;)V",
		at = @At("HEAD"),
		require = 0
	)
	private void warpthread$makeRoomForStates(IForgeRegistryInternal<Block> blocks, RegistryManager stage, CallbackInfo ci) {
		if (!(GameData.BlockCallbacks.getBlockStateIDMap() instanceof IdMapperAccessor mapper)) {
			return;
		}
		int states = 0;
		for (Block block : blocks) {
			states += block.getStateDefinition().getPossibleStates().size();
		}
		if (mapper.warpthread$ids() instanceof Reference2IntOpenHashMap<?> ids) {
			ids.ensureCapacity(states);
		}
		if (mapper.warpthread$things() instanceof ArrayList<?> things) {
			things.ensureCapacity(states);
		}
	}
}
