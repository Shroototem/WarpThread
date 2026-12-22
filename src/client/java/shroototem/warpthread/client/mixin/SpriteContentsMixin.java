package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import java.util.List;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.client.layer2.WarpThreadSpriteContentsBridge;

@Mixin(SpriteContents.class)
public abstract class SpriteContentsMixin implements WarpThreadSpriteContentsBridge {
	@Shadow
	private NativeImage[] byMipLevel;

	@Shadow
	@Final
	private MipmapStrategy mipmapStrategy;

	@Shadow
	@Final
	private float alphaCutoffBias;

	@Shadow
	@Final
	private List<MetadataSectionType.WithValue<?>> additionalMetadata;

	@Redirect(
		method = "<init>(Lnet/minecraft/resources/Identifier;Lnet/minecraft/client/resources/metadata/animation/FrameSize;Lcom/mojang/blaze3d/platform/NativeImage;Ljava/util/Optional;Ljava/util/List;Ljava/util/Optional;)V",
		at = @At(
			value = "INVOKE",
			target = "Lcom/mojang/blaze3d/platform/NativeImage;computeTransparency()Lcom/mojang/blaze3d/platform/Transparency;"
		)
	)
	private Transparency warpthread$reuseCachedTransparency(NativeImage image) {
		Transparency cached = ClientAtlasCacheBridge.getCachedTransparencyOverride();
		return cached != null ? cached : image.computeTransparency();
	}

	@Override
	public NativeImage[] warpthread$getByMipLevel() {
		return this.byMipLevel;
	}

	@Override
	public void warpthread$setByMipLevel(NativeImage[] images) {
		this.byMipLevel = images;
	}

	@Override
	public MipmapStrategy warpthread$getMipmapStrategy() {
		return this.mipmapStrategy;
	}

	@Override
	public float warpthread$getAlphaCutoffBias() {
		return this.alphaCutoffBias;
	}

	@Override
	public List<MetadataSectionType.WithValue<?>> warpthread$getAdditionalMetadata() {
		return this.additionalMetadata;
	}
}
