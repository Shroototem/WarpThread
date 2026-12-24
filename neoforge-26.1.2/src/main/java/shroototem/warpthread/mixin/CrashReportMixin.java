package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.CrashReport;
import net.minecraft.util.MemoryReserve;
import net.neoforged.fml.loading.FMLEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.HardwareReportDelay;

/** Marks the crash report that the game only writes for practice. */
@Mixin(CrashReport.class)
public abstract class CrashReportMixin {
	@WrapMethod(method = "preload", require = 0)
	private static void warpthread$practiceReport(Operation<Void> original) {
		if (FMLEnvironment.getDist().isClient() && !WarpThreadRuntime.isBootCompleted()) {
			// The memory that is set aside for running out of memory cannot wait.
			MemoryReserve.allocate();
			HardwareReportDelay.postpone(() -> original.call());
		} else {
			HardwareReportDelay.runPractice(() -> original.call());
		}
	}
}
