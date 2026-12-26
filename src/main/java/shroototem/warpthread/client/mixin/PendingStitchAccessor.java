package shroototem.warpthread.client.mixin;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.SpriteId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "net.minecraft.client.resources.model.sprite.AtlasManager$PendingStitch")
public interface PendingStitchAccessor {
	@Invoker("preparations")
	CompletableFuture<SpriteLoader.Preparations> warpthread$preparations();

	@Invoker("joinAndUpload")
	void warpthread$joinAndUpload(Map<SpriteId, TextureAtlasSprite> spriteLookup);
}
