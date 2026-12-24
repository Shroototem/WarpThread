package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RegisterMenuScreensEvent.class)
public abstract class RegisterMenuScreensEventMixin {
	@WrapMethod(method = "register")
	private <M extends AbstractContainerMenu, U extends Screen & MenuAccess<M>> void warpthread$syncRegister(
		MenuType<? extends M> menuType,
		MenuScreens.ScreenConstructor<M, U> screenConstructor,
		Operation<Void> original
	) {
		synchronized (this) {
			original.call(menuType, screenConstructor);
		}
	}
}
