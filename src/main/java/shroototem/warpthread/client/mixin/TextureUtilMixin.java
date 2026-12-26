package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.client.layer2.FastPixels;
import shroototem.warpthread.layer4.MixinNeighbours;

@Mixin(value = TextureUtil.class, priority = 500)
public abstract class TextureUtilMixin {
	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "solidify", at = @At("HEAD"), cancellable = true, require = 0)
	private static void warpthread$fastSolidify(NativeImage image, CallbackInfo ci) {
		if (!warpthread$isOurs() || image == null || image.format() != NativeImage.Format.RGBA) {
			return;
		}
		long ptr = image.getPointer();
		if (ptr == 0L) {
			return;
		}
		FastPixels.solidifyRgba(ptr, image.getWidth(), image.getHeight());
		ci.cancel();
	}

	@Unique
	private static boolean warpthread$isOurs() {
		Boolean ours = warpthread$ours;
		if (ours == null) {
			ours = MixinNeighbours.changing(TextureUtil.class).isEmpty();
			warpthread$ours = ours;
		}
		return ours;
	}
}
