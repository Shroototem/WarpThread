package shroototem.warpthread.client.mixin;

import com.google.common.collect.ImmutableMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * Instantiates block-entity renderers in parallel across CPU cores during resource reload, retrying any
 * provider that needs the render thread (or throws off-thread) sequentially on the render thread and
 * assembling the result map in exact provider order.
 */
@Mixin(value = BlockEntityRenderers.class, priority = 500)
public abstract class BlockEntityRenderersParallelMixin {
	@Shadow
	@Final
	private static Map<BlockEntityType<?>, BlockEntityRendererProvider<?, ?>> PROVIDERS;

	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "createEntityRenderers", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$parallelCreateRenderers(
		BlockEntityRendererProvider.Context context,
		CallbackInfoReturnable<Map<BlockEntityType<?>, BlockEntityRenderer<?, ?>>> cir
	) {
		Boolean ok = warpthread$ours;
		if (ok == null) {
			ok = MixinNeighbours.changing(BlockEntityRenderers.class).isEmpty();
			warpthread$ours = ok;
		}
		if (!ok || Runtime.getRuntime().availableProcessors() < 4 || PROVIDERS.size() < 16) {
			return;
		}
		List<Map.Entry<BlockEntityType<?>, BlockEntityRendererProvider<?, ?>>> entries =
			new ArrayList<>(PROVIDERS.entrySet());
		int count = entries.size();
		BlockEntityRenderer<?, ?>[] created = new BlockEntityRenderer<?, ?>[count];
		boolean[] retryOnMain = new boolean[count];

		IntStream.range(0, count).parallel().forEach(GameLoader.eachIndex(i -> {
			try {
				created[i] = entries.get(i).getValue().create(context);
			} catch (Throwable ignored) {
				retryOnMain[i] = true;
			}
		}));

		ImmutableMap.Builder<BlockEntityType<?>, BlockEntityRenderer<?, ?>> builder =
			ImmutableMap.builderWithExpectedSize(count);
		for (int i = 0; i < count; i++) {
			Map.Entry<BlockEntityType<?>, BlockEntityRendererProvider<?, ?>> entry = entries.get(i);
			BlockEntityType<?> type = entry.getKey();
			BlockEntityRenderer<?, ?> renderer = created[i];
			if (retryOnMain[i]) {
				try {
					renderer = entry.getValue().create(context);
				} catch (Exception e) {
					throw new IllegalStateException(
						"Failed to create model for " + BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type), e
					);
				}
			}
			builder.put(type, renderer);
		}
		cir.setReturnValue(builder.build());
	}
}
