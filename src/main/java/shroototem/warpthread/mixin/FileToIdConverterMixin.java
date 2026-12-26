package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer1.ListingAhead;
import shroototem.warpthread.layer1.NamespaceListing;

@Mixin(FileToIdConverter.class)
public abstract class FileToIdConverterMixin {
	@WrapOperation(
		method = "listMatchingResources",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/server/packs/resources/ResourceManager;listResources(Ljava/lang/String;Ljava/util/function/Predicate;)Ljava/util/Map;"
		),
		require = 0
	)
	private Map<Identifier, Resource> warpthread$listWithSharedFilter(
		ResourceManager manager,
		String directory,
		Predicate<Identifier> filter,
		Operation<Map<Identifier, Resource>> original
	) {
		Map<Identifier, Resource> prepared = ListingAhead.take(manager, (FileToIdConverter) (Object) this);
		if (prepared != null) {
			return prepared;
		}
		// This filter only looks at the end of the name, so several threads can use it.
		NamespaceListing.allowSharing(filter);
		try {
			return original.call(manager, directory, filter);
		} finally {
			NamespaceListing.allowSharing(null);
		}
	}

	@WrapOperation(
		method = "listMatchingResourceStacks",
		at = @At(
			value = UnlessReplaced.INVOKE,
			target = "Lnet/minecraft/server/packs/resources/ResourceManager;listResourceStacks(Ljava/lang/String;Ljava/util/function/Predicate;)Ljava/util/Map;"
		),
		require = 0
	)
	private Map<Identifier, List<Resource>> warpthread$listStacksWithSharedFilter(
		ResourceManager manager,
		String directory,
		Predicate<Identifier> filter,
		Operation<Map<Identifier, List<Resource>>> original
	) {
		NamespaceListing.allowSharing(filter);
		try {
			return original.call(manager, directory, filter);
		} finally {
			NamespaceListing.allowSharing(null);
		}
	}
}
