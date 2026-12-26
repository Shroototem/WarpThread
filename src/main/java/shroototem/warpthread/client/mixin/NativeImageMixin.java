package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.client.layer2.FastPixels;
import shroototem.warpthread.layer4.MixinNeighbours;

@Mixin(value = NativeImage.class, priority = 500)
public abstract class NativeImageMixin {
	@Shadow
	@Final
	private NativeImage.Format format;

	@Shadow
	@Final
	private int width;

	@Shadow
	@Final
	private int height;

	@Shadow
	private long pixels;

	@Shadow
	protected abstract void checkAllocated();

	@Unique
	private static volatile Boolean warpthread$ours;

	@Inject(method = "computeTransparency(IIII)Lcom/mojang/blaze3d/platform/Transparency;", at = @At("HEAD"), cancellable = true, require = 0)
	private void warpthread$fastComputeTransparency(int x0, int y0, int x1, int y1, CallbackInfoReturnable<Transparency> cir) {
		if (!warpthread$isOurs()) {
			return;
		}
		this.checkAllocated();
		if (this.format != NativeImage.Format.RGBA) {
			cir.setReturnValue(Transparency.NONE);
			return;
		}
		if (x0 < 0 || y0 < 0 || x1 > this.width || y1 > this.height || (long) this.width * this.height * 4L > Integer.MAX_VALUE) {
			return;
		}
		int flags = FastPixels.computeTransparencyFlags(this.pixels, this.width, x0, y0, x1, y1);
		cir.setReturnValue(Transparency.of((flags & 1) != 0, (flags & 2) != 0));
	}

	@Unique
	private static boolean warpthread$isOurs() {
		Boolean ours = warpthread$ours;
		if (ours == null) {
			ours = MixinNeighbours.changing(NativeImage.class).isEmpty();
			warpthread$ours = ours;
		}
		return ours;
	}
}
