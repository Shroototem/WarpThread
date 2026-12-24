package shroototem.warpthread.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.ArrayList;
import java.util.List;
//? if neoforge
//import java.util.Set;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.SpriteSourceList;
import net.minecraft.client.renderer.texture.atlas.sources.DirectoryLister;
import net.minecraft.resources.FileToIdConverter;
//? if neoforge
//import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer1.ListingAhead;

@Mixin(SpriteSourceList.class)
public abstract class SpriteSourceListMixin {
	@Shadow
	@Final
	private List<SpriteSource> sources;

	@WrapMethod(
		//? if neoforge {
		/*method = "list(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/util/Set;)Ljava/util/List;",
		*///?} else {
		method = "list(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/List;",
		//?}
		require = 0
	)
	private List<SpriteSource.Loader> warpthread$listFoldersAhead(
		ResourceManager manager,
		//? if neoforge
		//Set<MetadataSectionType<?>> additionalMetadata,
		Operation<List<SpriteSource.Loader>> original
	) {
		if (WarpThreadRuntime.isBootCompleted()) {
			//? if neoforge {
			/*return original.call(manager, additionalMetadata);
			*///?} else {
			return original.call(manager);
			//?}
		}
		List<FileToIdConverter> folders = new ArrayList<>();
		for (SpriteSource source : this.sources) {
			if (source instanceof DirectoryLister folder) {
				folders.add(new FileToIdConverter("textures/" + folder.sourcePath(), ".png"));
			}
		}
		ListingAhead.begin(manager, folders, Util.backgroundExecutor());
		try {
			//? if neoforge {
			/*return original.call(manager, additionalMetadata);
			*///?} else {
			return original.call(manager);
			//?}
		} finally {
			ListingAhead.end();
		}
	}
}
