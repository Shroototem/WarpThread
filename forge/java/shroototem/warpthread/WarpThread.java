package shroototem.warpthread;

import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(WarpThread.MOD_ID)
public final class WarpThread {
	public static final String MOD_ID = "warpthread";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public WarpThread() {
		WarpThreadRuntime.initializePreLaunch();
		LOGGER.info("[WarpThread] Forge mod initialized.");
	}
}
