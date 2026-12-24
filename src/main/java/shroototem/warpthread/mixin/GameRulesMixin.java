package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Mods add their game rules while they are built side by side, but the game's list cannot take two at once and may
 * lose one. WarpThread changes which mods are built at the same time, so it makes sure that this cannot happen.
 */
@Mixin(GameRules.class)
public abstract class GameRulesMixin {
	@WrapMethod(method = "register", require = 0)
	private static <T extends GameRules.Value<T>> GameRules.Key<T> warpthread$oneAtATime(
		String name,
		GameRules.Category category,
		GameRules.Type<T> type,
		Operation<GameRules.Key<T>> original
	) {
		// A field of our own would still be empty while the game adds its rules, which happens as this class is set up.
		synchronized (GameRules.class) {
			return original.call(name, category, type);
		}
	}
}
