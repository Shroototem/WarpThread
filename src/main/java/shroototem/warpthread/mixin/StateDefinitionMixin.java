package shroototem.warpthread.mixin;

import java.util.List;
import net.minecraft.world.level.block.state.StateDefinition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer4.StateValueRows;

@Mixin(StateDefinition.class)
public abstract class StateDefinitionMixin {
	@Redirect(
		method = "createMultiPropertyStates",
		at = @At(value = UnlessReplaced.INVOKE, target = "Lcom/google/common/collect/Lists;cartesianProduct(Ljava/util/List;)Ljava/util/List;", remap = false),
		require = 0
	)
	private static <B> List<List<B>> warpthread$reuseValueRows(List<? extends List<? extends B>> values) {
		return StateValueRows.product(values);
	}
}
