package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer1.NamespaceListing;

@Mixin(MultiPackResourceManager.class)
public abstract class MultiPackResourceManagerMixin {
	@Shadow
	@Final
	private Map<String, FallbackResourceManager> namespacedManagers;

	@Inject(method = "listResources", at = @At("HEAD"), require = 0)
	private void warpthread$listNamespaces(
		String directory,
		Predicate<Identifier> filter,
		CallbackInfoReturnable<Map<Identifier, Resource>> cir,
		@Share("listed") LocalRef<Map<FallbackResourceManager, Map<Identifier, Resource>>> listed
	) {
		// An invalid directory gets its error from the game.
		if (!WarpThreadRuntime.isBootCompleted() && !directory.endsWith("/")) {
			listed.set(NamespaceListing.list(this.namespacedManagers.values(), directory, filter));
		}
	}

	@WrapOperation(
		method = "listResources",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/server/packs/resources/FallbackResourceManager;listResources(Ljava/lang/String;Ljava/util/function/Predicate;)Ljava/util/Map;"
		),
		require = 0
	)
	private Map<Identifier, Resource> warpthread$useListedNamespace(
		FallbackResourceManager namespace,
		String directory,
		Predicate<Identifier> filter,
		Operation<Map<Identifier, Resource>> original,
		@Share("listed") LocalRef<Map<FallbackResourceManager, Map<Identifier, Resource>>> listed
	) {
		Map<FallbackResourceManager, Map<Identifier, Resource>> namespaces = listed.get();
		Map<Identifier, Resource> resources = namespaces == null ? null : namespaces.remove(namespace);
		return resources == null ? original.call(namespace, directory, filter) : resources;
	}
}
