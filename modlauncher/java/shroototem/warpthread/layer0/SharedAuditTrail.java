package shroototem.warpthread.layer0;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * The loader's record of what changed which class, with lists that several threads may use at once. The
 * original ones can break when two threads read the same class at the same moment.
 */
final class SharedAuditTrail<T> extends ConcurrentHashMap<String, List<T>> {
	private static final long serialVersionUID = 1L;

	SharedAuditTrail(Map<String, List<T>> soFar) {
		soFar.forEach((name, entries) -> put(name, new CopyOnWriteArrayList<>(entries)));
	}

	@Override
	public List<T> computeIfAbsent(String name, Function<? super String, ? extends List<T>> maker) {
		List<T> known = get(name);
		return known != null ? known : super.computeIfAbsent(name, key -> new CopyOnWriteArrayList<>(maker.apply(key)));
	}
}
