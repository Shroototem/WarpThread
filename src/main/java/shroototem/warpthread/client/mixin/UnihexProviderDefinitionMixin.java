package shroototem.warpthread.client.mixin;

import com.mojang.blaze3d.font.GlyphProvider;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.client.layer2.ClientAtlasCacheBridge;
import shroototem.warpthread.client.layer2.ClientUnihexCacheBridge;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.UnihexCacheCodec;

@Mixin(UnihexProvider.Definition.class)
public abstract class UnihexProviderDefinitionMixin {
	@Shadow
	@Final
	private Identifier hexFile;

	@SuppressWarnings("rawtypes")
	@Shadow
	@Final
	private List sizeOverrides;

	@Unique
	private static final ThreadLocal<PendingWrite> WARPTHREAD$PENDING_WRITE = new ThreadLocal<>();

	@Inject(method = "load", at = @At("HEAD"), cancellable = true)
	private void warpthread$tryLoadCachedUnihex(
		ResourceManager resourceManager,
		CallbackInfoReturnable<GlyphProvider> cir
	) {
		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service == null || !WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS)) {
			return;
		}
		String key = this.hexFile.toString();
		long packHash = ClientAtlasCacheBridge.computePackListHash(resourceManager);
		long configHash = ClientUnihexCacheBridge.computeConfigHash(this.hexFile, this.sizeOverrides, packHash);

		long t0 = System.nanoTime();
		Optional<UnihexCacheCodec.CachedUnihexTable> cached = service.tryReadUnihex(key, configHash);
		if (cached.isPresent()) {
			GlyphProvider reconstructed = ClientUnihexCacheBridge.reconstruct(cached.get());
			if (reconstructed != null) {
				service.recordUnihexRestoreNanos(System.nanoTime() - t0);
				cir.setReturnValue(reconstructed);
				return;
			}
		}
		WARPTHREAD$PENDING_WRITE.set(new PendingWrite(service, key, configHash));
	}

	@Inject(method = "load", at = @At("RETURN"))
	private void warpthread$snapshotUnihexForCache(
		ResourceManager resourceManager,
		CallbackInfoReturnable<GlyphProvider> cir
	) {
		PendingWrite pending = WARPTHREAD$PENDING_WRITE.get();
		if (pending == null) {
			return;
		}
		WARPTHREAD$PENDING_WRITE.remove();
		if (cir.getReturnValue() instanceof UnihexProvider provider) {
			UnihexCacheCodec.CachedUnihexTable snapshot =
				ClientUnihexCacheBridge.snapshot(pending.key(), pending.configHash(), provider);
			if (snapshot != null) {
				pending.service().submitUnihexWrite(snapshot);
			}
		}
	}

	@Unique
	private record PendingWrite(AtlasCacheService service, String key, long configHash) {
	}
}
