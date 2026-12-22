package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BlockEntityRenderers.class)
public abstract class BlockEntityRenderersMixin {
	@WrapMethod(method = "register")
	private static <T extends BlockEntity, S extends BlockEntityRenderState> void warpthread$syncRegister(
		BlockEntityType<? extends T> blockEntityType,
		BlockEntityRendererProvider<T, S> blockEntityRendererProvider,
		Operation<Void> original
	) {
		synchronized (BlockEntityRenderers.class) {
			original.call(blockEntityType, blockEntityRendererProvider);
		}
	}
}
