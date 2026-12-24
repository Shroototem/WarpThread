package shroototem.warpthread.layer3;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;

public final class ClassPrefetchGuard {
	public record GuardResult(boolean allowed, int workerThreads, String disableReason) {
	}

	private static final List<String> INCOMPATIBLE_AGENT_PREFIXES = List.of(
		"-javaagent:",
		"-agentlib:jdwp",
		"-xrunjdwp",
		"-agentlib:instrument",
		"-agentpath:"
	);

	private ClassPrefetchGuard() {
	}

	public static GuardResult evaluateCurrentJvm() {
		int cores = Runtime.getRuntime().availableProcessors();
		List<String> args;
		try {
			args = ManagementFactory.getRuntimeMXBean().getInputArguments();
		} catch (Throwable ignored) {
			args = List.of();
		}
		return evaluateEnvironment(cores, args);
	}

	public static GuardResult evaluateEnvironment(int availableProcessors, List<String> jvmInputArguments) {
		if (availableProcessors < 4) {
			return new GuardResult(false, 0, "Insufficient logical CPUs (" + availableProcessors + " < 4)");
		}
		if (jvmInputArguments != null) {
			for (String arg : jvmInputArguments) {
				if (arg == null) {
					continue;
				}
				String lower = arg.toLowerCase(Locale.ROOT);
				for (String prefix : INCOMPATIBLE_AGENT_PREFIXES) {
					if (lower.startsWith(prefix)) {
						return new GuardResult(false, 0, "Incompatible JVM agent detected: " + arg);
					}
				}
			}
		}
		int workers = Math.min(Math.max(1, availableProcessors - 2), 4);
		return new GuardResult(true, workers, null);
	}
}
