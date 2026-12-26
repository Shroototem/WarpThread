package shroototem.warpthread.mixin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import shroototem.warpthread.LoaderHooks;
import shroototem.warpthread.layer0.ClassMemoryHeadroom;
import shroototem.warpthread.layer0.LoaderTransformCache;
import shroototem.warpthread.layer0.UnlessReplaced;
import shroototem.warpthread.layer1.ResourceLookupFilter;

public final class WarpThreadMixinPlugin implements IMixinConfigPlugin {
	@Override
	public void onLoad(String mixinPackage) {
		ClassMemoryHeadroom.start();
		UnlessReplaced.register();
		LoaderTransformCache.install();
		ResourceLookupFilter.install(WarpThreadMixinPlugin.class.getClassLoader());
		LoaderHooks.recordPreBootUptime();
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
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
