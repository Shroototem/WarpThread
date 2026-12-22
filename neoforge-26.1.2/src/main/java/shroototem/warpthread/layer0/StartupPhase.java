package shroototem.warpthread.layer0;

public enum StartupPhase {
	JVM_PRE_BOOT("JVM + Loader Pre-Boot"),
	PRE_LAUNCH("WarpThread preLaunch"),
	MAIN_PRE_BOOTSTRAP("Main Pre-Bootstrap"),
	BOOTSTRAP("Bootstrap"),
	POST_BOOTSTRAP_MAIN("Post-Bootstrap Main"),
	MOD_INIT("Minecraft & Mod Init"),
	WINDOW_GPU_INIT("Window & GPU Init"),
	CLIENT_SETUP("Client Managers Setup"),
	RESOURCE_DISCOVERY("Resource Discovery"),
	RESOURCE_RELOAD("Resource Reload"),
	ATLAS_STITCHING("  Atlas Reload (incl. wait)"),
	MODEL_BAKING("  Model Reload (incl. wait)"),
	TOTAL_BOOT("Total WarpThread Time"),
	TOTAL_JVM_WALL("Total JVM Wall Time");

	private final String displayName;

	StartupPhase(String displayName) {
		this.displayName = displayName;
	}

	public String displayName() {
		return this.displayName;
	}
}
