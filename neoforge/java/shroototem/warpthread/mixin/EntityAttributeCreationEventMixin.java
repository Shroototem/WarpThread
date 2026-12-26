package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(EntityAttributeCreationEvent.class)
public abstract class EntityAttributeCreationEventMixin {
	@WrapMethod(method = "put")
	private void warpthread$syncPut(
		EntityType<? extends LivingEntity> entity,
		AttributeSupplier map,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(entity, map);
		}
	}
}
