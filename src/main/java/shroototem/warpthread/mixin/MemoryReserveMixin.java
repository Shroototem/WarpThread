package shroototem.warpthread.mixin;

import net.minecraft.util.MemoryReserve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(MemoryReserve.class)
public abstract class MemoryReserveMixin {
	/**
	 * Releasing the reserve runs three full collections in a row, each of which stops every loading thread.
	 * During startup the freed 10 MB can wait for the next normal collection. Once the title screen is up,
	 * the vanilla behaviour is back, so running out of memory in a world is handled as before.
	 */
	@Redirect(method = "release", at = @At(value = UnlessReplaced.INVOKE, target = "Ljava/lang/System;gc()V"), require = 0)
	private static void warpthread$skipCollectionsDuringBoot() {
		if (WarpThreadRuntime.isBootCompleted()) {
			System.gc();
		}
	}
}
