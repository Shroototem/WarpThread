package shroototem.warpthread.mixin;

import java.util.Map;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.registries.RegistryManager;
import net.neoforged.neoforge.registries.RegistrySnapshot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer0.RegistrySnapshotSync;

@Mixin(RegistryManager.class)
public abstract class RegistryManagerMixin {
	@Shadow
	private static Map<Identifier, RegistrySnapshot> vanillaSnapshot;

	@Shadow
	private static Map<Identifier, RegistrySnapshot> frozenSnapshot;

	@Shadow
	public static Map<Identifier, RegistrySnapshot> takeSnapshot(RegistryManager.SnapshotType snapshotType) {
		throw new AssertionError();
	}

	@Inject(method = "takeVanillaSnapshot", at = @At("HEAD"), cancellable = true)
	private static void warpthread$asyncVanillaSnapshot(CallbackInfo ci) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)) {
			return;
		}
		RegistrySnapshotSync.startVanillaAsync(
			() -> takeSnapshot(RegistryManager.SnapshotType.FULL),
			snap -> vanillaSnapshot = snap
		);
		ci.cancel();
	}

	@Inject(method = "takeFrozenSnapshot", at = @At("HEAD"), cancellable = true)
	private static void warpthread$asyncFrozenSnapshot(CallbackInfo ci) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_0_CORE)) {
			return;
		}
		RegistrySnapshotSync.startFrozenAsync(
			() -> takeSnapshot(RegistryManager.SnapshotType.SYNC_TO_CLIENT),
			snap -> frozenSnapshot = snap
		);
		ci.cancel();
	}

	@Inject(method = "revertToVanilla", at = @At("HEAD"))
	private static void warpthread$awaitVanillaBeforeRevert(CallbackInfo ci) {
		RegistrySnapshotSync.awaitVanillaSnapshot();
	}

	@Inject(method = "revertToFrozen", at = @At("HEAD"))
	private static void warpthread$awaitFrozenBeforeRevert(CallbackInfo ci) {
		RegistrySnapshotSync.awaitFrozenSnapshot();
	}
}
