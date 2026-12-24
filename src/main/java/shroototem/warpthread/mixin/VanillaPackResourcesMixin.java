package shroototem.warpthread.mixin;

import com.mojang.serialization.DataResult;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.util.FileUtil;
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

@Mixin(VanillaPackResources.class)
public abstract class VanillaPackResourcesMixin {
	@Shadow
	@Final
	private Map<PackType, List<Path>> pathsForType;

	@Unique
	private final ConcurrentHashMap<PackType, PathNormalization.ResolvedZipLocation[]> warpthread$resolvedPaths =
		new ConcurrentHashMap<>();

	@Unique
	private PathNormalization.ResolvedZipLocation[] warpthread$getResolvedPaths(PackType packType, List<Path> paths) {
		PathNormalization.ResolvedZipLocation[] cached = this.warpthread$resolvedPaths.get(packType);
		if (cached != null) {
			return cached;
		}
		PathNormalization.ResolvedZipLocation[] resolved = new PathNormalization.ResolvedZipLocation[paths.size()];
		for (int i = 0; i < paths.size(); i++) {
			resolved[i] = PathNormalization.extractArchivePathFromZipFsPath(paths.get(i)).orElse(null);
		}
		this.warpthread$resolvedPaths.putIfAbsent(packType, resolved);
		return resolved;
	}

	@Inject(method = "getResource", at = @At("HEAD"), cancellable = true)
	private void warpthread$getResource(
		PackType packType,
		Identifier location,
		CallbackInfoReturnable<IoSupplier<InputStream>> cir
	) {
		VfsService service = WarpThreadRuntime.vfsService();
		if (service == null) {
			return;
		}
		List<Path> paths = this.pathsForType.get(packType);
		if (paths == null || paths.isEmpty()) {
			return;
		}
		PathNormalization.ResolvedZipLocation[] resolved = warpthread$getResolvedPaths(packType, paths);
		boolean anyIndexed = false;
		for (PathNormalization.ResolvedZipLocation loc : resolved) {
			if (loc != null && service.resolveArchiveId(loc.archivePath()) != null) {
				anyIndexed = true;
				break;
			}
		}
		if (!anyIndexed) {
			return;
		}

		DataResult<List<String>> decomposedResult = FileUtil.decomposePath(location.getPath());
		if (decomposedResult.error().isPresent()) {
			return;
		}
		List<String> decomposed = decomposedResult.result().get();

		String namespace = location.getNamespace();
		String pathStr = location.getPath();
		for (int i = 0; i < paths.size(); i++) {
			PathNormalization.ResolvedZipLocation loc = resolved[i];
			if (loc != null) {
				Integer archiveId = service.resolveArchiveId(loc.archivePath());
				if (archiveId != null) {
					String entryPath = loc.subPrefix() + namespace + "/" + pathStr;
					Optional<IoSupplier<InputStream>> res = service.getResource(archiveId, entryPath);
					if (res == null) {
						return;
					}
					if (res.isPresent()) {
						cir.setReturnValue(res.get());
						return;
					}
					continue;
				}
			}
			Path candidate = FileUtil.resolvePath(paths.get(i).resolve(namespace), decomposed);
			if (Files.exists(candidate) && PathPackResources.validatePath(candidate)) {
				cir.setReturnValue(IoSupplier.create(candidate));
				return;
			}
		}
		cir.setReturnValue(null);
	}

	@Inject(method = "listResources", at = @At("HEAD"), cancellable = true)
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
		List<Path> paths = this.pathsForType.get(packType);
		if (paths == null || paths.isEmpty()) {
			return;
		}
		PathNormalization.ResolvedZipLocation[] resolved = warpthread$getResolvedPaths(packType, paths);
		boolean anyIndexed = false;
		for (PathNormalization.ResolvedZipLocation loc : resolved) {
			if (loc != null && service.resolveArchiveId(loc.archivePath()) != null) {
				anyIndexed = true;
				break;
			}
		}
		if (!anyIndexed) {
			return;
		}

		DataResult<List<String>> decomposedResult = FileUtil.decomposePath(path);
		if (decomposedResult.error().isPresent()) {
			return;
		}
		List<String> decomposed = decomposedResult.result().get();

		if (paths.size() == 1) {
			PathNormalization.ResolvedZipLocation loc = resolved[0];
			if (loc != null) {
				Integer archiveId = service.resolveArchiveId(loc.archivePath());
				if (archiveId != null
					&& service.listResourcesAtPrefix(archiveId, loc.subPrefix(), namespace, path, output)) {
					ci.cancel();
				}
			}
			return;
		}

		// Earlier roots win, exactly like vanilla: the asset index is listed before the client jar, and the jar
		// ships stub files (e.g. an empty font/include/unifont.json) that must never replace the real ones.
		Map<Identifier, IoSupplier<InputStream>> merged = new HashMap<>();
		for (int i = 0; i < paths.size(); i++) {
			PathNormalization.ResolvedZipLocation loc = resolved[i];
			if (loc != null) {
				Integer archiveId = service.resolveArchiveId(loc.archivePath());
				if (archiveId != null) {
					if (!service.listResourcesAtPrefix(archiveId, loc.subPrefix(), namespace, path, merged::putIfAbsent)) {
						return;
					}
					continue;
				}
			}
			PathPackResources.listPath(namespace, paths.get(i).resolve(namespace), decomposed, merged::putIfAbsent);
		}
		merged.forEach(output);
		ci.cancel();
	}
}
