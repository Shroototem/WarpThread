package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ItemLike;
import net.neoforged.neoforge.event.ModifyDefaultComponentsEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ModifyDefaultComponentsEvent.class)
public abstract class ModifyDefaultComponentsEventMixin {
	@WrapMethod(method = "modify(Lnet/minecraft/world/level/ItemLike;Lnet/neoforged/neoforge/event/ModifyDefaultComponentsEvent$Initializer;)V")
	private void warpthread$syncModify(
		ItemLike item,
		ModifyDefaultComponentsEvent.Initializer initializer,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(item, initializer);
		}
	}

	@WrapMethod(method = "modifyMatching(Lnet/neoforged/neoforge/event/ModifyDefaultComponentsEvent$ItemWithComponentsPredicate;Lnet/neoforged/neoforge/event/ModifyDefaultComponentsEvent$Initializer;)V")
	private void warpthread$syncModifyMatching(
		ModifyDefaultComponentsEvent.ItemWithComponentsPredicate predicate,
		ModifyDefaultComponentsEvent.Initializer initializer,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(predicate, initializer);
		}
	}
}
