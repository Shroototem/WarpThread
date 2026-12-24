package shroototem.warpthread.mixin;

import net.neoforged.neoforge.registries.GameData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.layer0.RegistrySnapshotSync;
import shroototem.warpthread.layer4.ShapeUnions;
import shroototem.warpthread.layer4.StateValueRows;

@Mixin(GameData.class)
public abstract class GameDataMixin {
	@Inject(method = "unfreezeData", at = @At("HEAD"))
	private static void warpthread$awaitVanillaSnapshotBeforeUnfreeze(CallbackInfo ci) {
		RegistrySnapshotSync.awaitVanillaSnapshot();
	}

	@Inject(method = "freezeData", at = @At("RETURN"))
	private static void warpthread$endFreezeData(CallbackInfo ci) {
		WarpThread.LOGGER.info("[WarpThread] Registries: {} block shapes added up in one go, {} state tables reused ({} made).",
			ShapeUnions.merged(), StateValueRows.reused(), StateValueRows.tables());
		StateValueRows.close();
	}
}
