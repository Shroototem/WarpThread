package shroototem.warpthread.early;

import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraftforge.forgespi.language.ILifecycleEvent;
import net.minecraftforge.forgespi.language.IModLanguageProvider;
import net.minecraftforge.forgespi.language.ModFileScanData;

/** Forge looks for languages that mods are written in right before it puts the mods together. No mod uses this one, only the time counts. */
public final class EarlyStart implements IModLanguageProvider {
	public EarlyStart() {
		LauncherPatch.install();
	}

	@Override
	public String name() {
		return "warpthread_early";
	}

	@Override
	public Consumer<ModFileScanData> getFileVisitor() {
		return scan -> { };
	}

	@Override
	public <R extends ILifecycleEvent<R>> void consumeLifecycleEvent(Supplier<R> event) {
	}
}
