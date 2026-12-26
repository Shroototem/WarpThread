package shroototem.warpthread.layer0;

import java.util.Collection;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.spongepowered.asm.mixin.injection.InjectionPoint;
import org.spongepowered.asm.mixin.injection.InjectionPoint.AtCode;
import org.spongepowered.asm.mixin.injection.points.BeforeInvoke;
import org.spongepowered.asm.mixin.injection.struct.InjectionPointData;

/**
 * A place for hooks inside of a method that steps back when another mod has replaced the whole method. With the usual
 * place Mixin stops the game then, even for a hook with {@code require = 0}.
 */
public final class UnlessReplaced {
	private static final String NAMESPACE = "WARPTHREAD";
	private static final String INVOKE_CODE = "INVOKE_UNLESS_REPLACED";

	/** Like {@code INVOKE}. */
	public static final String INVOKE = NAMESPACE + ":" + INVOKE_CODE;

	private UnlessReplaced() {
	}

	/** Has to run before the first mixin is applied. */
	public static void register() {
		InjectionPoint.register(Invoke.class, NAMESPACE);
	}

	@AtCode(namespace = NAMESPACE, value = INVOKE_CODE)
	public static final class Invoke extends BeforeInvoke {
		private boolean replaced;

		public Invoke(InjectionPointData data) {
			super(data);
		}

		/** Mixin only asks this about a method that came from another mixin, right before it looks for the place. */
		@Override
		public boolean checkPriority(int targetPriority, int mixinPriority) {
			this.replaced = true;
			return true;
		}

		@Override
		public boolean find(String desc, InsnList code, Collection<AbstractInsnNode> found) {
			boolean stepBack = this.replaced;
			this.replaced = false;
			return !stepBack && super.find(desc, code, found);
		}
	}
}
