package shroototem.warpthread.layer0;

/** {@code Math.clamp}, which Java 17 does not have. */
public final class Clamp {
	private Clamp() {
	}

	public static int of(long value, int min, int max) {
		return (int) Math.min(max, Math.max(value, min));
	}

	public static long of(long value, long min, long max) {
		return Math.min(max, Math.max(value, min));
	}
}
