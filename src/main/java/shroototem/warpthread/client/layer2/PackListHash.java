package shroototem.warpthread.client.layer2;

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
	private PackListHash() {
	}

	public static long compute(ResourceManager resourceManager) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			List<PackResources> packs = resourceManager.listPacks().toList();
			for (PackResources pack : packs) {
				byte[] idBytes = pack.packId().getBytes(StandardCharsets.UTF_8);
				md.update(idBytes);
				md.update((byte) 0);
			}
			//? if >=1.21.11 {
			try {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null && mc.options != null) {
					int filtering = mc.options.textureFiltering().get().ordinal();
					int anisotropy = mc.options.maxAnisotropyBit().get();
					ByteBuffer optBuf = ByteBuffer.allocate(8);
					optBuf.putInt(filtering);
					optBuf.putInt(anisotropy);
					md.update(optBuf.array());
				}
			} catch (Throwable ignored) {
				// Ignore in headless/test contexts where Minecraft options are unavailable.
			}
			//?}
			return ByteBuffer.wrap(md.digest()).getLong();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
	}
}
