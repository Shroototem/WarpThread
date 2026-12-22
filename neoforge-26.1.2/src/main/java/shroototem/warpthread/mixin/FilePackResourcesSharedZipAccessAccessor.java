package shroototem.warpthread.mixin;

import java.io.File;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.server.packs.FilePackResources$SharedZipFileAccess")
public interface FilePackResourcesSharedZipAccessAccessor {
	@Accessor("file")
	File warpthread$getFile();
}
