package shroototem.warpthread.layer4;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.TreeSet;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

/** Finds out from the loaded class itself whether some other mod has changed it, whichever mod that is. */
public final class MixinNeighbours {
	private static final String OWN_MIXINS = "shroototem.warpthread.";

	private MixinNeighbours() {
	}

	/** Names of the mixins of other mods that added code to one of these classes; empty when there are none. */
	public static Set<String> changing(Class<?>... classes) {
		Set<String> found = new TreeSet<>();
		for (Class<?> type : classes) {
			try {
				for (Method method : type.getDeclaredMethods()) {
					MixinMerged merged = method.getAnnotation(MixinMerged.class);
					if (merged != null && !merged.mixin().startsWith(OWN_MIXINS)) {
						found.add(merged.mixin());
					}
				}
			} catch (Throwable t) {
				// Cannot tell, so assume the class is not ours alone.
				found.add("unknown (" + t + ")");
			}
		}
		return found;
	}
}
