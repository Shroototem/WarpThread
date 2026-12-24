package shroototem.warpthread;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

public final class WarpThreadPreLaunch implements PreLaunchEntrypoint {
	@Override
	public void onPreLaunch() {
		WarpThreadRuntime.initializePreLaunch();
	}
}
