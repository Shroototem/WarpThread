package shroototem.warpthread.client.mixin;

import com.google.common.reflect.TypeToken;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.function.BiConsumer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.neoforged.neoforge.client.renderstate.AvatarRenderStateModifier;
import net.neoforged.neoforge.client.renderstate.MapDecorationRenderStateModifier;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RegisterRenderStateModifiersEvent.class)
public abstract class RegisterRenderStateModifiersEventMixin {
	@WrapMethod(method = "registerEntityModifier(Lcom/google/common/reflect/TypeToken;Ljava/util/function/BiConsumer;)V")
	private <E extends Entity, S extends EntityRenderState> void warpthread$syncEntityToken(
		TypeToken<? extends EntityRenderer<? extends E, ? extends S>> rendererType,
		BiConsumer<E, S> modifier,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(rendererType, modifier);
		}
	}

	@WrapMethod(method = "registerEntityModifier(Ljava/lang/Class;Ljava/util/function/BiConsumer;)V")
	private <E extends Entity, S extends EntityRenderState> void warpthread$syncEntityClass(
		Class<? extends EntityRenderer<? extends E, ? extends S>> rendererType,
		BiConsumer<E, S> modifier,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(rendererType, modifier);
		}
	}

	@WrapMethod(method = "registerAvatarEntityModifier")
	private void warpthread$syncAvatar(
		AvatarRenderStateModifier modifier,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(modifier);
		}
	}

	@WrapMethod(method = "registerMapModifier")
	private void warpthread$syncMap(
		BiConsumer<MapItemSavedData, MapRenderState> modifier,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(modifier);
		}
	}

	@WrapMethod(method = "registerMapDecorationModifier")
	private void warpthread$syncMapDecoration(
		ResourceKey<MapDecorationType> decoration,
		MapDecorationRenderStateModifier modifier,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(decoration, modifier);
		}
	}
}
