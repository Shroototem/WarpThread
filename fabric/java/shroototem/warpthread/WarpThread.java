package shroototem.warpthread;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer5.KnotTransformerBridge;

public class WarpThread implements ModInitializer {
	public static final String MOD_ID = "warpthread";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		KnotTransformerBridge.notifyGameLaunchStarted();
		LOGGER.info("[WarpThread] Initialized.");
	}
}
