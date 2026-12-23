package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.platform.GLX;
import org.spongepowered.asm.mixin.Mixin;

/** Lets two threads ask for the processor name. The game would give the second one "unknown" in the meantime. */
@Mixin(GLX.class)
public abstract class GlxMixin {
	@WrapMethod(method = "_getCpuInfo", require = 0)
	private static String warpthread$oneAtATime(Operation<String> original) {
		synchronized (GLX.class) {
			return original.call();
		}
	}
}
