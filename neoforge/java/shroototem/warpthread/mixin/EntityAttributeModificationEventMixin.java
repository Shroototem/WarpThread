package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.neoforged.neoforge.event.entity.EntityAttributeModificationEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(EntityAttributeModificationEvent.class)
public abstract class EntityAttributeModificationEventMixin {
	@WrapMethod(method = "add(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/core/Holder;D)V")
	private void warpthread$syncAddWithValue(
		EntityType<? extends LivingEntity> entityType,
		Holder<Attribute> attribute,
		double value,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(entityType, attribute, value);
		}
	}

	@WrapMethod(method = "add(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/core/Holder;)V")
	private void warpthread$syncAddDefault(
		EntityType<? extends LivingEntity> entityType,
		Holder<Attribute> attribute,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(entityType, attribute);
		}
	}

	@WrapMethod(method = "has")
	private boolean warpthread$syncHas(
		EntityType<? extends LivingEntity> entityType,
		Holder<Attribute> attribute,
		Operation<Boolean> original
	) {
		synchronized (this) {
			return original.call(entityType, attribute);
		}
	}
}
