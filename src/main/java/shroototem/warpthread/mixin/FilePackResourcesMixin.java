package shroototem.warpthread.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.packs.FilePackResources;
//? if >=1.20.5
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer1.VfsService;

@Mixin(FilePackResources.class)
public abstract class FilePackResourcesMixin {
	//? if >=1.20.2 {
	@Shadow
	@Final
	private String prefix;
	//?} else {
	/*@Shadow
	@Final
	private File file;
	*///?}

	@Unique
	private Path warpthread$archivePath;

	@Unique
	private final Map<PackType, Set<String>> warpthread$namespaces = new ConcurrentHashMap<>();

	//? if >=1.20.2 {
	@Inject(method = "<init>", at = @At("TAIL"))
	private void warpthread$captureArchivePath(
		//? if >=1.20.5 {
		PackLocationInfo location,
		@Coerce Object zipFileAccess,
		//?} else {
		/*String name,
		@Coerce Object zipFileAccess,
		boolean builtin,
		*///?}
		String prefix,
		CallbackInfo ci
	) {
		if (zipFileAccess instanceof FilePackResourcesSharedZipAccessAccessor accessor) {
			File file = accessor.warpthread$getFile();
			if (file != null) {
				this.warpthread$archivePath = file.toPath().toAbsolutePath().normalize();
			}
		}
	}
	//?} else {
	/*@Inject(method = "<init>", at = @At("TAIL"))
	private void warpthread$captureArchivePath(CallbackInfo ci) {
		if (this.file != null) {
			this.warpthread$archivePath = this.file.toPath().toAbsolutePath().normalize();
		}
	}
	*///?}

	@Unique
	private String warpthread$prefix() {
		//? if >=1.20.2 {
		return this.prefix;
		//?} else
		//return "";
	}

	@Inject(
		method = "getResource(Ljava/lang/String;)Lnet/minecraft/server/packs/resources/IoSupplier;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void warpthread$getResource(String path, CallbackInfoReturnable<IoSupplier<InputStream>> cir) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null || this.warpthread$archivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$archivePath);
		if (archiveId == null) {
			return;
		}
		String fullPath = warpthread$prefix().isEmpty() ? path : warpthread$prefix() + "/" + path;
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
		if (service == null || this.warpthread$archivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$archivePath);
		if (archiveId == null) {
			return;
		}
		Set<String> namespaces = service.getNamespaces(archiveId, warpthread$prefix(), packType);
		if (namespaces != null) {
			cir.setReturnValue(namespaces);
		}
	}

	/** A pack is asked twice in a row, and looks through its whole file each time if it is not in the index. */
	@WrapMethod(method = "getNamespaces(Lnet/minecraft/server/packs/PackType;)Ljava/util/Set;", require = 0)
	private Set<String> warpthread$rememberNamespaces(PackType packType, Operation<Set<String>> original) {
		if (WarpThreadRuntime.isBootCompleted()) {
			return original.call(packType);
		}
		Set<String> known = this.warpthread$namespaces.get(packType);
		if (known == null) {
			known = Set.copyOf(original.call(packType));
			this.warpthread$namespaces.put(packType, known);
		}
		return new HashSet<>(known);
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
		if (service == null || this.warpthread$archivePath == null) {
			return;
		}
		Integer archiveId = service.resolveArchiveId(this.warpthread$archivePath);
		if (archiveId == null) {
			return;
		}
		if (service.listResources(archiveId, warpthread$prefix(), packType, namespace, path, true, output)) {
			ci.cancel();
		}
	}
}
