package shroototem.warpthread.client.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer0.LayerId;

/**
 * Pre-bakes pure CPU {@link LayerDefinition#bakeRoot()} geometry in parallel across worker cores while startup
 * resource reload is running, handing each pre-baked {@link ModelPart} out once via O(1) remove on the render
 * thread so repeated calls still receive fresh mutable instances.
 */
@Mixin(value = EntityModelSet.class, priority = 500)
public abstract class EntityModelSetMixin {
	@Unique
	private volatile ConcurrentHashMap<ModelLayerLocation, ModelPart> warpthread$preBaked;

	@Inject(method = "<init>", at = @At("RETURN"), require = 0)
	private void warpthread$preBakeLayersAsync(Map<ModelLayerLocation, LayerDefinition> roots, CallbackInfo ci) {
		if (roots == null
			|| roots.size() < 32
			|| WarpThreadRuntime.isBootCompleted()
			|| Runtime.getRuntime().availableProcessors() < 4
			|| !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_4_MODELS)) {
			return;
		}
		ConcurrentHashMap<ModelLayerLocation, ModelPart> cache = new ConcurrentHashMap<>(roots.size() * 2);
		this.warpthread$preBaked = cache;
		List<Map.Entry<ModelLayerLocation, LayerDefinition>> entries = new ArrayList<>(roots.entrySet());
		CompletableFuture.supplyAsync(GameLoader.supply(() -> {
			entries.parallelStream().forEach(GameLoader.each(entry -> {
				if (WarpThreadRuntime.isBootCompleted()) {
					return;
				}
				try {
					ModelPart baked = entry.getValue().bakeRoot();
					if (baked != null && !WarpThreadRuntime.isBootCompleted()) {
						cache.put(entry.getKey(), baked);
					}
				} catch (Throwable ignored) {
					// Any failing layer will bake normally on the render thread and report the original error.
				}
			}));
			return null;
		}));
	}

	@Inject(method = "bakeLayer", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$takePreBakedLayer(ModelLayerLocation location, CallbackInfoReturnable<ModelPart> cir) {
		ConcurrentHashMap<ModelLayerLocation, ModelPart> cache = this.warpthread$preBaked;
		if (cache == null) {
			return;
		}
		if (WarpThreadRuntime.isBootCompleted()) {
			this.warpthread$preBaked = null;
			cache.clear();
			return;
		}
		ModelPart ready = cache.remove(location);
		if (ready != null) {
			cir.setReturnValue(ready);
		}
	}
}
