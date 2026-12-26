package shroototem.warpthread.client.mixin;

import com.mojang.text2speech.Narrator;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer2.LazyNarrator;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.UnlessReplaced;

@Mixin(value = GameNarrator.class, priority = 500)
public abstract class GameNarratorMixin {
	@Shadow
	@Final
	private Narrator narrator;

	@Redirect(
		method = "<init>",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lcom/mojang/text2speech/Narrator;getNarrator()Lcom/mojang/text2speech/Narrator;"
		),
		require = 0
	)
	private static Narrator warpthread$lazyNarrator() {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return Narrator.getNarrator();
		}
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.options != null && mc.options.narrator().get() != NarratorStatus.OFF) {
				return Narrator.getNarrator();
			}
		} catch (Throwable ignored) {
			// Fall back to lazy proxy if options aren't ready yet.
		}
		return new LazyNarrator();
	}

	@Inject(method = "updateNarratorStatus", at = @At("HEAD"))
	private void warpthread$initNarratorOnEnable(NarratorStatus status, CallbackInfo ci) {
		if (status != NarratorStatus.OFF && this.narrator instanceof LazyNarrator lazy) {
			lazy.ensureInitialized();
		}
	}
}
