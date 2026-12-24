package shroototem.warpthread.client.mixin;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.LanguageManager;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ReloadInstance;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Unit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer1.LanguagePrefetch;

@Mixin(ReloadableResourceManager.class)
public abstract class ClientReloadMixin {
	@Shadow
	@Final
	private PackType type;

	@Inject(method = "createReload", at = @At("RETURN"), require = 0)
	private void warpthread$readLanguages(
		Executor backgroundExecutor,
		Executor gameExecutor,
		CompletableFuture<Unit> waitingFor,
		List<PackResources> packs,
		CallbackInfoReturnable<ReloadInstance> cir
	) {
		Minecraft minecraft = Minecraft.getInstance();
		if (this.type != PackType.CLIENT_RESOURCES || WarpThreadRuntime.isBootCompleted() || minecraft == null) {
			return;
		}
		Set<String> languages = new LinkedHashSet<>();
		languages.add("en_us");
		LanguageManager manager = minecraft.getLanguageManager();
		if (manager != null) {
			//? if >=1.19.4 {
			languages.add(manager.getSelected());
			//?} else
			//languages.add(manager.getSelected().getCode());
		}
		LanguagePrefetch.start((ResourceManager) (Object) this, languages);
		ReloadInstance reload = cir.getReturnValue();
		if (reload != null) {
			reload.done().whenComplete((result, error) -> LanguagePrefetch.stop());
		}
	}
}
