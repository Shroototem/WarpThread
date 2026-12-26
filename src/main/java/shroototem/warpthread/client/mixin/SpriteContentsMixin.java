package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
//? if >=26.1
import com.mojang.blaze3d.platform.Transparency;
import java.util.List;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.client.layer2.WarpThreadSpriteContentsBridge;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = SpriteContents.class, priority = 500)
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

	@Unique
	private boolean warpthread$alreadySolidified;

	@Inject(method = "increaseMipLevel(I)V", at = @At("HEAD"), cancellable = true)
	private void warpthread$skipRedundantSolidify(int mipLevel, CallbackInfo ci) {
		if (mipLevel == 0 && this.warpthread$alreadySolidified) {
			ci.cancel();
		}
	}

	//? if >=26.1 {
	@Redirect(
		method = "<init>(Lnet/minecraft/resources/Identifier;Lnet/minecraft/client/resources/metadata/animation/FrameSize;Lcom/mojang/blaze3d/platform/NativeImage;Ljava/util/Optional;Ljava/util/List;Ljava/util/Optional;)V",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lcom/mojang/blaze3d/platform/NativeImage;computeTransparency()Lcom/mojang/blaze3d/platform/Transparency;"
		),
		require = 0
	)
	private Transparency warpthread$reuseCachedTransparency(NativeImage image) {
		Transparency cached = ClientAtlasCacheBridge.getCachedTransparencyOverride();
		return cached != null ? cached : image.computeTransparency();
	}
	//?}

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

	@Override
	public boolean warpthread$isAlreadySolidified() {
		return this.warpthread$alreadySolidified;
	}

	@Override
	public void warpthread$setAlreadySolidified(boolean value) {
		this.warpthread$alreadySolidified = value;
	}
}
