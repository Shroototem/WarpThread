package shroototem.warpthread.early;

import cpw.mods.modlauncher.api.ITransformer;
import java.util.List;
import net.neoforged.neoforgespi.coremod.ICoreMod;

/** NeoForge asks this for changes to classes right before it puts the mods together. There are none, only the time counts. */
public final class EarlyStart implements ICoreMod {
	@Override
	public Iterable<? extends ITransformer<?>> getTransformers() {
		LauncherPatch.install();
		return List.of();
	}
}
