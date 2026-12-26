package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.client.layer2.FastPixels;
import shroototem.warpthread.layer4.MixinNeighbours;

@Mixin(value = MipmapGenerator.class, priority = 500)
public abstract class MipmapGeneratorMixin {
	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "alphaTestCoverage", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$fastAlphaTestCoverage(
		NativeImage image,
		float alphaCutoff,
		float alphaScale,
		CallbackInfoReturnable<Float> cir
	) {
		if (!warpthread$isOurs() || image == null || image.format() != NativeImage.Format.RGBA) {
			return;
		}
		long ptr = image.getPointer();
		if (ptr == 0L) {
			return;
		}
		cir.setReturnValue(FastPixels.alphaTestCoverage(ptr, image.getWidth(), image.getHeight(), alphaCutoff, alphaScale));
	}

	@Inject(method = "scaleAlphaToCoverage", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$fastScaleAlphaToCoverage(
		NativeImage image,
		float desiredCoverage,
		float alphaCutoff,
		float alphaCutoffBias,
		CallbackInfo ci
	) {
		if (!warpthread$isOurs() || image == null || image.format() != NativeImage.Format.RGBA) {
			return;
		}
		long ptr = image.getPointer();
		if (ptr == 0L) {
			return;
		}
		FastPixels.scaleAlphaToCoverage(ptr, image.getWidth(), image.getHeight(), desiredCoverage, alphaCutoff, alphaCutoffBias);
		ci.cancel();
	}

	@Unique
	private static boolean warpthread$isOurs() {
		Boolean ours = warpthread$ours;
		if (ours == null) {
			ours = MixinNeighbours.changing(MipmapGenerator.class).isEmpty();
			warpthread$ours = ours;
		}
		return ours;
	}
}
