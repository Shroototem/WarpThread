package shroototem.warpthread.client.layer2;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
//? if >=1.21.11
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.ResourceManager;

/** Tells whether saved textures and glyphs still belong to the resource packs in use. */
public final class PackListHash {
	private record CachedHash(WeakReference<ResourceManager> manager, int filtering, int anisotropy, long hash) {
	}

	private static volatile CachedHash last;

	private PackListHash() {
	}

	public static long compute(ResourceManager resourceManager) {
		int filtering = -1;
		int anisotropy = -1;
		//? if >=1.21.11 {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc != null && mc.options != null) {
				filtering = mc.options.textureFiltering().get().ordinal();
				anisotropy = mc.options.maxAnisotropyBit().get();
			}
		} catch (Throwable ignored) {
			// Ignore in headless/test contexts where Minecraft options are unavailable.
		}
		//?}
		CachedHash cached = last;
		if (cached != null
			&& resourceManager != null
			&& cached.manager().get() == resourceManager
			&& cached.filtering() == filtering
			&& cached.anisotropy() == anisotropy) {
			return cached.hash();
		}
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			List<PackResources> packs = resourceManager.listPacks().toList();
			for (PackResources pack : packs) {
				byte[] idBytes = pack.packId().getBytes(StandardCharsets.UTF_8);
				md.update(idBytes);
				md.update((byte) 0);
			}
			//? if >=1.21.11 {
			if (filtering >= 0) {
				ByteBuffer optBuf = ByteBuffer.allocate(8);
				optBuf.putInt(filtering);
				optBuf.putInt(anisotropy);
				md.update(optBuf.array());
			}
			//?}
			long hash = ByteBuffer.wrap(md.digest()).getLong();
			if (resourceManager != null) {
				last = new CachedHash(new WeakReference<>(resourceManager), filtering, anisotropy, hash);
			}
			return hash;
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}
}
