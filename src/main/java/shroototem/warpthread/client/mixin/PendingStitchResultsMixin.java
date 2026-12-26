package shroototem.warpthread.client.mixin;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.model.sprite.SpriteId;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * Pre-sizes the combined sprite lookup {@link HashMap} to the exact total sprite count across all atlases,
 * avoiding a dozen full-table rehashes on the render thread during atlas upload.
 */
@Mixin(value = AtlasManager.PendingStitchResults.class, priority = 500)
public abstract class PendingStitchResultsMixin {
	@Shadow
	@Final
	private List<?> pendingStitches;

	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "joinAndUpload", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$preSizedJoinAndUpload(
		CallbackInfoReturnable<Map<SpriteId, TextureAtlasSprite>> cir
	) {
		Boolean ok = warpthread$ours;
		if (ok == null) {
			ok = MixinNeighbours.changing(AtlasManager.PendingStitchResults.class).isEmpty();
			warpthread$ours = ok;
		}
		if (!ok || this.pendingStitches == null || this.pendingStitches.isEmpty()) {
			return;
		}
		int totalSprites = 0;
		for (int i = 0; i < this.pendingStitches.size(); i++) {
			if (this.pendingStitches.get(i) instanceof PendingStitchAccessor stitch) {
				SpriteLoader.Preparations prep = stitch.warpthread$preparations().join();
				if (prep != null && prep.regions() != null) {
					totalSprites += prep.regions().size();
				}
			}
		}
		int capacity = totalSprites > 0 ? Math.max(16, (int) (totalSprites / 0.75f) + 1) : 16;
		Map<SpriteId, TextureAtlasSprite> result = new HashMap<>(capacity);
		for (int i = 0; i < this.pendingStitches.size(); i++) {
			if (this.pendingStitches.get(i) instanceof PendingStitchAccessor stitch) {
				stitch.warpthread$joinAndUpload(result);
			}
		}
		cir.setReturnValue(result);
	}
}
