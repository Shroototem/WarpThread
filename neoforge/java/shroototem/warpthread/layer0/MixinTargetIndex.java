package shroototem.warpthread.layer0;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Answers "could any mixin have something to do with this class?" from hash lookups. A {@code false} is
 * definite. A {@code true} only means the question has to go to Mixin itself.
 */
final class MixinTargetIndex {
	private final Set<String> targets;
	private final Set<String> packages;
	/** Live, because Mixin adds nest hosts while it applies mixins. Has to be safe to read without a lock. */
	private final Map<String, ?> nestHosts;

	/**
	 * @param packages mixin packages, each ending in a dot
	 */
	MixinTargetIndex(Set<String> targets, Set<String> packages, Map<String, ?> nestHosts) {
		this.targets = new HashSet<>(targets);
		this.packages = new HashSet<>(packages);
		this.nestHosts = nestHosts;
	}

	boolean mayConcern(String className) {
		if (this.targets.contains(className) || this.nestHosts.containsKey(className)) {
			return true;
		}
		for (int dot = className.indexOf('.'); dot >= 0; dot = className.indexOf('.', dot + 1)) {
			if (this.packages.contains(className.substring(0, dot + 1))) {
				return true;
			}
		}
		return false;
	}
}
