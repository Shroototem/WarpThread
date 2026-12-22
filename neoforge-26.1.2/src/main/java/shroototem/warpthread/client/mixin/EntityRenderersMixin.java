package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(EntityRenderers.class)
public abstract class EntityRenderersMixin {
	@WrapMethod(method = "register")
	private static <T extends Entity> void warpthread$syncRegister(
		EntityType<? extends T> entityType,
		EntityRendererProvider<T> entityRendererProvider,
		Operation<Void> original
	) {
		synchronized (EntityRenderers.class) {
			original.call(entityType, entityRendererProvider);
		}
	}
}
