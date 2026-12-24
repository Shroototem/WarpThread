package shroototem.warpthread;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.StartupPhase;
import shroototem.warpthread.layer5.KnotTransformerBridge;

public class WarpThread implements ModInitializer {
	public static final String MOD_ID = "warpthread";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		KnotTransformerBridge.notifyGameLaunchStarted();
		WarpThreadRuntime.profiler().beginPhaseOnce(StartupPhase.MOD_INIT);
		LOGGER.info("[WarpThread] Initialized.");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
