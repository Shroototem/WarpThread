package shroototem.warpthread.client.mixin;

import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.renderer.texture.SpriteContents$AnimatedTexture")
public interface AnimatedTextureAccessor {
	@Accessor("frames")
	List<?> warpthread$getFrames();

	@Accessor("frameRowSize")
	int warpthread$getFrameRowSize();

	@Accessor("interpolateFrames")
	boolean warpthread$isInterpolateFrames();
}
