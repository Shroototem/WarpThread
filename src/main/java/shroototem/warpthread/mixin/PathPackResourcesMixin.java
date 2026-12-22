package shroototem.warpthread.mixin;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer1.PathNormalization;
import shroototem.warpthread.layer1.VfsService;

@Mixin(PathPackResources.class)
public abstract class PathPackResourcesMixin {
	@Shadow
	@Final
	private Path root;

	@Unique
	private volatile boolean warpthread$zipChecked;

	@Unique
	private Path warpthread$zipArchivePath;

	@Unique
	private String warpthread$zipSubPrefix;

	@Unique
	private void warpthread$ensureZipLocation() {
		if (this.warpthread$zipChecked) {
			return;
		}
		PathNormalization.ResolvedZipLocation resolved =
			PathNormalization.extractArchivePathFromZipFsPath(this.root).orElse(null);
		if (resolved != null) {
			this.warpthread$zipArchivePath = resolved.archivePath();
			this.warpthread$zipSubPrefix = resolved.subPrefix();
		}
		this.warpthread$zipChecked = true;
	}

	@Inject(method = "getRootResource", at = @At("HEAD"), cancellable = true)
	private void warpthread$getRootResource(String[] path, CallbackInfoReturnable<IoSupplier<InputStream>> cir) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		warpthread$ensureZipLocation();
		if (this.warpthread$zipArchivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$zipArchivePath);
		if (archiveId == null) {
			return;
		}
		String fullPath = this.warpthread$zipSubPrefix + String.join("/", path);
		Optional<IoSupplier<InputStream>> result = service.getResource(archiveId, fullPath);
		if (result != null) {
			cir.setReturnValue(result.orElse(null));
		}
	}

	@Inject(
		method = "getResource(Lnet/minecraft/server/packs/PackType;Lnet/minecraft/resources/Identifier;)Lnet/minecraft/server/packs/resources/IoSupplier;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void warpthread$getResource(
		PackType packType,
		Identifier location,
		CallbackInfoReturnable<IoSupplier<InputStream>> cir
	) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		warpthread$ensureZipLocation();
		if (this.warpthread$zipArchivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$zipArchivePath);
		if (archiveId == null) {
			return;
		}
		String fullPath = this.warpthread$zipSubPrefix
			+ packType.getDirectory() + "/" + location.getNamespace() + "/" + location.getPath();
		Optional<IoSupplier<InputStream>> result = service.getResource(archiveId, fullPath);
		if (result != null) {
			cir.setReturnValue(result.orElse(null));
		}
	}

	@Inject(
		method = "getNamespaces(Lnet/minecraft/server/packs/PackType;)Ljava/util/Set;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void warpthread$getNamespaces(PackType packType, CallbackInfoReturnable<Set<String>> cir) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		warpthread$ensureZipLocation();
		if (this.warpthread$zipArchivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$zipArchivePath);
		if (archiveId == null) {
			return;
		}
		Set<String> namespaces = service.getNamespaces(archiveId, this.warpthread$zipSubPrefix, packType);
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
		warpthread$ensureZipLocation();
		if (this.warpthread$zipArchivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$zipArchivePath);
		if (archiveId == null) {
			return;
		}
		if (service.listResources(archiveId, this.warpthread$zipSubPrefix, packType, namespace, path, false, output)) {
			ci.cancel();
		}
	}
}
