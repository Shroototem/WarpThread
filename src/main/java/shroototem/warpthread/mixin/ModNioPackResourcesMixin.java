package shroototem.warpthread.mixin;

import java.io.InputStream;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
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

@Mixin(targets = "net.fabricmc.fabric.impl.resource.pack.ModNioPackResources")
public abstract class ModNioPackResourcesMixin {
	@Shadow(remap = false)
	@Final
	private ModContainer mod;

	@Shadow(remap = false)
	@Final
	private List<Path> basePaths;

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
		if (this.basePaths != null && this.basePaths.size() == 1) {
			Path base = this.basePaths.getFirst();
			PathNormalization.ResolvedZipLocation resolved =
				PathNormalization.extractArchivePathFromZipFsPath(base).orElse(null);
			if (resolved != null) {
				this.warpthread$zipArchivePath = resolved.archivePath();
				this.warpthread$zipSubPrefix = resolved.subPrefix();
			} else if (base != null && base.getFileSystem() != FileSystems.getDefault() && this.mod != null) {
				ModOrigin origin = this.mod.getOrigin();
				if (origin != null && origin.getKind() == ModOrigin.Kind.PATH && origin.getPaths().size() == 1) {
					this.warpthread$zipArchivePath = origin.getPaths().getFirst().toAbsolutePath().normalize();
					String rawSub = PathNormalization.normalizeZipEntryPath(base.toString());
					this.warpthread$zipSubPrefix = rawSub.isEmpty() ? "" : PathNormalization.normalizePrefix(rawSub);
				}
			}
		}
		this.warpthread$zipChecked = true;
	}

	@Inject(method = "readNamespaces(Ljava/util/List;Ljava/lang/String;)Ljava/util/Map;", at = @At("HEAD"), cancellable = true, remap = false)
	private static void warpthread$readNamespaces(
		List<Path> basePaths,
		String modId,
		CallbackInfoReturnable<Map<PackType, Set<String>>> cir
	) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null || basePaths == null || basePaths.size() != 1) {
			return;
		}
		PathNormalization.ResolvedZipLocation resolved =
			PathNormalization.extractArchivePathFromZipFsPath(basePaths.getFirst()).orElse(null);
		if (resolved == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(resolved.archivePath());
		if (archiveId == null) {
			return;
		}
		Map<PackType, Set<String>> result = new EnumMap<>(PackType.class);
		for (PackType packType : PackType.values()) {
			Set<String> namespaces = service.getNamespaces(archiveId, resolved.subPrefix(), packType);
			if (namespaces == null) {
				return;
			}
			result.put(packType, namespaces);
		}
		cir.setReturnValue(result);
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
