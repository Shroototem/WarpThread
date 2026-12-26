package shroototem.warpthread.client.mixin;

import com.google.common.collect.ImmutableMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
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
 * Instantiates entity renderers in parallel across CPU cores when no other mod modifies {@link EntityRenderers},
 * retrying any provider that needs the render thread sequentially and preserving exact provider order.
 */
@Mixin(value = EntityRenderers.class, priority = 500)
public abstract class EntityRenderersParallelMixin {
	@Shadow
	@Final
	private static Map<EntityType<?>, EntityRendererProvider<?>> PROVIDERS;

	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "createEntityRenderers", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$parallelCreateRenderers(
		EntityRendererProvider.Context context,
		CallbackInfoReturnable<Map<EntityType<?>, EntityRenderer<?, ?>>> cir
	) {
		Boolean ok = warpthread$ours;
		if (ok == null) {
			ok = MixinNeighbours.changing(EntityRenderers.class).isEmpty();
			warpthread$ours = ok;
		}
		if (!ok || Runtime.getRuntime().availableProcessors() < 4 || PROVIDERS.size() < 16) {
			return;
		}
		List<Map.Entry<EntityType<?>, EntityRendererProvider<?>>> entries =
			new ArrayList<>(PROVIDERS.entrySet());
		int count = entries.size();
		EntityRenderer<?, ?>[] created = new EntityRenderer<?, ?>[count];
		boolean[] retryOnMain = new boolean[count];

		IntStream.range(0, count).parallel().forEach(GameLoader.eachIndex(i -> {
			try {
				created[i] = entries.get(i).getValue().create(context);
			} catch (Throwable ignored) {
				retryOnMain[i] = true;
			}
		}));

		ImmutableMap.Builder<EntityType<?>, EntityRenderer<?, ?>> builder =
			ImmutableMap.builderWithExpectedSize(count);
		for (int i = 0; i < count; i++) {
			Map.Entry<EntityType<?>, EntityRendererProvider<?>> entry = entries.get(i);
			EntityType<?> type = entry.getKey();
			EntityRenderer<?, ?> renderer = created[i];
			if (retryOnMain[i]) {
				try {
					renderer = entry.getValue().create(context);
				} catch (Exception e) {
					throw new IllegalArgumentException(
						"Failed to create model for " + BuiltInRegistries.ENTITY_TYPE.getKey(type), e
					);
				}
			}
			builder.put(type, renderer);
		}
		cir.setReturnValue(builder.build());
	}
}
