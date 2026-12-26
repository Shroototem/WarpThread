package shroototem.warpthread.client.mixin;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.client.resources.model.sprite.SpriteId;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.layer4.MixinNeighbours;

/**
 * Offloads the read-only duplicate-sprite warning check in {@link AtlasManager#updateSpriteMaps} to a
 * background worker with a pre-sized {@link HashMap} instead of building and discarding an 80k+ entry map
 * synchronously on the render thread.
 */
@Mixin(value = AtlasManager.class, priority = 500)
public abstract class AtlasManagerMixin {
	@Shadow
	@Final
	private static Logger LOGGER;

	@Shadow
	private Map<SpriteId, TextureAtlasSprite> spriteLookup;

	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "updateSpriteMaps", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$asyncDuplicateCheck(
		AtlasManager.PendingStitchResults results,
		CallbackInfo ci
	) {
		Boolean ok = warpthread$ours;
		if (ok == null) {
			ok = MixinNeighbours.changing(AtlasManager.class).isEmpty();
			warpthread$ours = ok;
		}
		if (!ok) {
			return;
		}
		Map<SpriteId, TextureAtlasSprite> lookup = results.joinAndUpload();
		this.spriteLookup = lookup;
		if (lookup.size() >= 1024) {
			Util.backgroundExecutor().execute(() -> warpthread$checkDuplicates(lookup));
		} else {
			warpthread$checkDuplicates(lookup);
		}
		ci.cancel();
	}

	@Unique
	private static void warpthread$checkDuplicates(Map<SpriteId, TextureAtlasSprite> lookup) {
		Identifier missing = MissingTextureAtlasSprite.getLocation();
		Map<Identifier, TextureAtlasSprite> seen = new HashMap<>(Math.max(16, (int) (lookup.size() / 0.75f) + 1));
		for (Map.Entry<SpriteId, TextureAtlasSprite> entry : lookup.entrySet()) {
			SpriteId spriteId = entry.getKey();
			Identifier texture = spriteId.texture();
			if (!texture.equals(missing)) {
				TextureAtlasSprite prev = seen.putIfAbsent(texture, entry.getValue());
				if (prev != null) {
					LOGGER.warn(
						"Duplicate sprite {} from atlas {}, already defined in atlas {}. This will be rejected in a future version",
						texture,
						spriteId.atlasLocation(),
						prev.atlasLocation()
					);
				}
			}
		}
	}
}
