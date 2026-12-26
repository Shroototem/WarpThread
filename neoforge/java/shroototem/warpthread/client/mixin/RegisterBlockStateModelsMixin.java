package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.serialization.MapCodec;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelDispatcher;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterBlockStateModels;
import net.neoforged.neoforge.client.model.block.CustomBlockModelDefinition;
import net.neoforged.neoforge.client.model.block.CustomUnbakedBlockStateModel;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RegisterBlockStateModels.class)
public abstract class RegisterBlockStateModelsMixin {
	@WrapMethod(method = "registerModel")
	private void warpthread$syncRegisterModel(
		Identifier id,
		MapCodec<? extends CustomUnbakedBlockStateModel> codec,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(id, codec);
		}
	}

	@WrapMethod(method = "registerDefinition")
	private void warpthread$syncRegisterDefinition(
		Identifier id,
		MapCodec<? extends CustomBlockModelDefinition> codec,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(id, codec);
		}
	}
}
