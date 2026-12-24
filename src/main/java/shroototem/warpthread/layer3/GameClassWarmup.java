package shroototem.warpthread.layer3;

import org.slf4j.Logger;

/**
 * Prepares the game's table of axis orders while the main thread is still busy with other things. It takes the
 * first blocks a tenth of a second. Only classes that need no other part of the game may be prepared like this:
 * two threads that prepare classes which need each other would wait for each other forever.
 */
public final class GameClassWarmup {
	private static final int MIN_CPUS = 4;

	private GameClassWarmup() {
	}

	public static void start(Logger logger) {
		if (Runtime.getRuntime().availableProcessors() < MIN_CPUS) {
			return;
		}
		ClassLoader loader = GameClassWarmup.class.getClassLoader();
		try {
			// The only thing the table needs, and the game needs it right away too. So it is ready before both.
			Class.forName("net.minecraft.util.Util", true, loader);
		} catch (ClassNotFoundException | LinkageError e) {
			logger.debug("[WarpThread] Could not prepare the axis orders", e);
			return;
		}
		Thread worker = new Thread(() -> {
			try {
				Class.forName("com.mojang.math.SymmetricGroup3", true, loader);
			} catch (ClassNotFoundException | LinkageError e) {
				logger.debug("[WarpThread] Could not prepare the axis orders", e);
			}
		}, "WarpThread-GameClasses");
		worker.setDaemon(true);
		worker.setContextClassLoader(loader);
		worker.start();
	}
}
