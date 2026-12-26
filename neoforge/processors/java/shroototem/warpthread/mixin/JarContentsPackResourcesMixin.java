package shroototem.warpthread.mixin;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.jarcontents.JarFileContents;
import net.neoforged.neoforge.resource.JarContentsPackResources;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer1.FilteredJarContents;
import shroototem.warpthread.layer1.PathNormalization;
import shroototem.warpthread.layer1.VfsService;

@Mixin(JarContentsPackResources.class)
public abstract class JarContentsPackResourcesMixin {
	@Shadow
	@Final
	private JarContents contents;

	@Shadow
	@Final
	private String prefix;

	@Unique
	private volatile boolean warpthread$pathChecked;

	@Unique
	private Path warpthread$jarPath;

	@Unique
	private String warpthread$normalizedPrefix;

	@Unique
	private Path warpthread$resolveJarPath() {
		if (!this.warpthread$pathChecked) {
			if (this.contents instanceof JarFileContents || this.contents instanceof FilteredJarContents) {
				Path primary = this.contents.getPrimaryPath();
				if (primary != null) {
					this.warpthread$jarPath = primary.toAbsolutePath().normalize();
					this.warpthread$normalizedPrefix =
						(this.prefix == null || this.prefix.isEmpty()) ? "" : PathNormalization.normalizePrefix(this.prefix);
				}
			}
			this.warpthread$pathChecked = true;
		}
		return this.warpthread$jarPath;
	}

	@Inject(method = "getResource(Ljava/lang/String;)Lnet/minecraft/server/packs/resources/IoSupplier;", at = @At("HEAD"), cancellable = true)
	private void warpthread$getResourceByPath(String path, CallbackInfoReturnable<IoSupplier<InputStream>> cir) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		Path jarPath = warpthread$resolveJarPath();
		if (jarPath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(jarPath);
		if (archiveId == null) {
			return;
		}
		String fullPath = this.warpthread$normalizedPrefix + path;
		Optional<IoSupplier<InputStream>> result = service.getResource(archiveId, fullPath);
		if (result != null) {
			cir.setReturnValue(result.orElse(null));
		}
	}

	@Inject(method = "getNamespaces(Lnet/minecraft/server/packs/PackType;)Ljava/util/Set;", at = @At("HEAD"), cancellable = true)
	private void warpthread$getNamespaces(PackType packType, CallbackInfoReturnable<Set<String>> cir) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		Path jarPath = warpthread$resolveJarPath();
		if (jarPath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(jarPath);
		if (archiveId == null) {
			return;
		}
		Set<String> namespaces = service.getNamespaces(archiveId, this.warpthread$normalizedPrefix, packType);
		if (namespaces != null) {
			cir.setReturnValue(namespaces);
		}
	}

	@Inject(
		method = "listResources(Lnet/minecraft/server/packs/PackType;Ljava/lang/String;Ljava/lang/String;Lnet/minecraft/server/packs/PackResources$ResourceOutput;)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void warpthread$listResources(
		PackType packType,
		String namespace,
		String path,
		PackResources.ResourceOutput output,
		CallbackInfo ci
	) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		Path jarPath = warpthread$resolveJarPath();
		if (jarPath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(jarPath);
		if (archiveId == null) {
			return;
		}
		if (service.listResources(archiveId, this.warpthread$normalizedPrefix, packType, namespace, path, false, output)) {
			ci.cancel();
		}
	}
}
