package shroototem.warpthread.client;

import net.fabricmc.api.ClientModInitializer;
import shroototem.warpthread.WarpThread;

public class WarpThreadClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		WarpThread.LOGGER.info("[WarpThread] Client initialized.");
	}
}
