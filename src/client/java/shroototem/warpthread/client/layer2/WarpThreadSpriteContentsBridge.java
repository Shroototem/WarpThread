package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.List;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.server.packs.metadata.MetadataSectionType;

public interface WarpThreadSpriteContentsBridge {
	NativeImage[] warpthread$getByMipLevel();

	void warpthread$setByMipLevel(NativeImage[] images);

	MipmapStrategy warpthread$getMipmapStrategy();

	float warpthread$getAlphaCutoffBias();

	List<MetadataSectionType.WithValue<?>> warpthread$getAdditionalMetadata();

	boolean warpthread$isAlreadySolidified();

	void warpthread$setAlreadySolidified(boolean value);
}
