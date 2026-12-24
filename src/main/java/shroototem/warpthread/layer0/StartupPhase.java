package shroototem.warpthread.layer0;

public enum StartupPhase {
	JVM_PRE_BOOT("JVM + Loader Pre-Boot"),
	PRE_LAUNCH("WarpThread preLaunch"),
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
