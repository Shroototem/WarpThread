package shroototem.warpthread.mixin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.registries.GameData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.RegistrySnapshotSync;
import shroototem.warpthread.layer4.ShapeUnions;
import shroototem.warpthread.layer4.StateValueRows;

@Mixin(GameData.class)
public abstract class GameDataMixin {
	@Unique
	private static final String TARGET_POST_EVENT =
		"Lnet/neoforged/fml/ModLoader;postEventWrapContainerInModOrder(Lnet/neoforged/bus/api/Event;)V";

	@Unique
	private static final ThreadLocal<PostRegisterState> WARPTHREAD$POST_STATE = new ThreadLocal<>();

	@Unique
	private static final ThreadLocal<Long> WARPTHREAD$FREEZE_START = new ThreadLocal<>();

	@Unique
	private static final class PostRegisterState {
		final List<Identifier> order;
		final long totalStart;
		int index;
		long eventStart;
		long lastEventEnd;

		PostRegisterState(List<Identifier> order, long totalStart) {
			this.order = order;
			this.totalStart = totalStart;
		}

		String nextLabel() {
			if (this.index < this.order.size()) {
				return this.order.get(this.index++).toString();
			}
			this.index++;
			return "unknown#" + this.index;
		}
	}

	@Inject(method = "postRegisterEvents", at = @At("HEAD"))
	private static void warpthread$beginPostRegisterEvents(CallbackInfo ci) {
		try {
			List<Identifier> order = new ArrayList<>(GameData.getRegistrationOrder());
			WARPTHREAD$POST_STATE.set(new PostRegisterState(order, System.nanoTime()));
		} catch (Throwable _) {
			WARPTHREAD$POST_STATE.remove();
		}
	}

	@Inject(
		method = "postRegisterEvents",
		at = @At(value = "INVOKE", target = TARGET_POST_EVENT, shift = At.Shift.BEFORE)
	)
	private static void warpthread$beforeSingleRegisterEvent(CallbackInfo ci) {
		PostRegisterState state = WARPTHREAD$POST_STATE.get();
		if (state != null) {
			state.eventStart = System.nanoTime();
		}
	}

	@Inject(
		method = "postRegisterEvents",
		at = @At(value = "INVOKE", target = TARGET_POST_EVENT, shift = At.Shift.AFTER)
	)
	private static void warpthread$afterSingleRegisterEvent(CallbackInfo ci) {
		PostRegisterState state = WARPTHREAD$POST_STATE.get();
		if (state != null && state.eventStart > 0L) {
			long now = System.nanoTime();
			state.lastEventEnd = now;
			double ms = (now - state.eventStart) / 1_000_000.0;
			String label = state.nextLabel();
			if (ms >= 50.0) {
				WarpThreadRuntime.profiler().recordInitPhase("RegisterEvent:" + label, ms);
			}
			state.eventStart = 0L;
		}
	}

	@Inject(method = "postRegisterEvents", at = @At("RETURN"))
	private static void warpthread$endPostRegisterEvents(CallbackInfo ci) {
		PostRegisterState state = WARPTHREAD$POST_STATE.get();
		WARPTHREAD$POST_STATE.remove();
		if (state != null) {
			long end = System.nanoTime();
			double totalMs = (end - state.totalStart) / 1_000_000.0;
			WarpThreadRuntime.profiler().recordInitPhase("GameData.postRegisterEvents", totalMs);
			if (state.lastEventEnd > 0L) {
				double tailMs = (end - state.lastEventEnd) / 1_000_000.0;
				if (tailMs >= 50.0) {
					WarpThreadRuntime.profiler().recordInitPhase("GameData.postRegisterTail", tailMs);
				}
			}
		}
	}

	@Inject(method = "unfreezeData", at = @At("HEAD"))
	private static void warpthread$awaitVanillaSnapshotBeforeUnfreeze(CallbackInfo ci) {
		RegistrySnapshotSync.awaitVanillaSnapshot();
	}

	@Inject(method = "freezeData", at = @At("HEAD"))
	private static void warpthread$beginFreezeData(CallbackInfo ci) {
		WARPTHREAD$FREEZE_START.set(System.nanoTime());
	}

	@Inject(method = "freezeData", at = @At("RETURN"))
	private static void warpthread$endFreezeData(CallbackInfo ci) {
		Long start = WARPTHREAD$FREEZE_START.get();
		WARPTHREAD$FREEZE_START.remove();
		if (start != null) {
			double ms = (System.nanoTime() - start) / 1_000_000.0;
			WarpThreadRuntime.profiler().recordInitPhase("GameData.freezeData", ms);
			WarpThread.LOGGER.info("[WarpThread] Registries: {} block shapes added up in one go, {} state tables reused ({} made).",
				ShapeUnions.merged(), StateValueRows.reused(), StateValueRows.tables());
			StateValueRows.close();
		}
	}
}
