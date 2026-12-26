package shroototem.warpthread.mixin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import shroototem.warpthread.layer0.ClassMemoryHeadroom;
import shroototem.warpthread.layer0.UnlessReplaced;

public final class WarpThreadMixinPlugin implements IMixinConfigPlugin {
	private static final String MOD_NIO_PACK_CLASS = "net/fabricmc/fabric/impl/resource/pack/ModNioPackResources.class";

	@Override
	public void onLoad(String mixinPackage) {
		ClassMemoryHeadroom.start();
		UnlessReplaced.register();
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if (mixinClassName.endsWith(".ModNioPackResourcesMixin")) {
			return WarpThreadMixinPlugin.class.getClassLoader().getResource(MOD_NIO_PACK_CLASS) != null;
		}
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
	}
}
