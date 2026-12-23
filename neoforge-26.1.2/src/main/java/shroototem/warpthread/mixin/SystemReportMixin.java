package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.SystemReport;
import org.spongepowered.asm.mixin.Mixin;
import shroototem.warpthread.layer0.HardwareReportDelay;

/** Puts off the hardware part of the practice crash report. */
@Mixin(SystemReport.class)
public abstract class SystemReportMixin {
	@WrapMethod(method = "ignoreErrors", require = 0)
	private void warpthread$hardwareLater(String group, Runnable action, Operation<Void> original) {
		if (!"hardware".equals(group) || !HardwareReportDelay.delay(() -> original.call(group, action))) {
			original.call(group, action);
		}
	}
}
