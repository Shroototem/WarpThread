package shroototem.warpthread.mixin;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.block.state.properties.Property;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.LazyStateMapCodec;
import shroototem.warpthread.layer4.StateValueRows;

@Mixin(value = StateDefinition.class, priority = 500)
public abstract class StateDefinitionMixin {
	@Shadow
	private static <O, S extends StateHolder<O, S>> MapCodec<S> createCodec(
		O owner,
		Function<O, S> defaultStateGetter,
		Map<String, Property<?>> propertiesByName
	) {
		throw new AssertionError();
	}

	@Redirect(
		method = "<init>",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/world/level/block/state/StateDefinition;createCodec(Ljava/lang/Object;Ljava/util/function/Function;Ljava/util/Map;)Lcom/mojang/serialization/MapCodec;"
		),
		require = 0
	)
	private static <O, S extends StateHolder<O, S>> MapCodec<S> warpthread$lazyPropertiesCodec(
		O owner,
		Function<O, S> defaultStateGetter,
		Map<String, Property<?>> propertiesByName
	) {
		if (propertiesByName.isEmpty()) {
			return createCodec(owner, defaultStateGetter, propertiesByName);
		}
		return new LazyStateMapCodec<>(() -> createCodec(owner, defaultStateGetter, propertiesByName));
	}

	@Redirect(
		method = "createMultiPropertyStates",
		at = @At(value = UnlessReplaced.INVOKE, target = "Lcom/google/common/collect/Lists;cartesianProduct(Ljava/util/List;)Ljava/util/List;", remap = false),
		require = 0
	)
	private static <B> List<List<B>> warpthread$reuseValueRows(List<? extends List<? extends B>> values) {
		return StateValueRows.product(values);
	}
}
