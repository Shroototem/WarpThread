package shroototem.warpthread.layer0;

import java.io.IOException;
import java.io.Reader;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.neoforged.accesstransformer.AccessTransformer;
import net.neoforged.accesstransformer.AccessTransformerList;
import net.neoforged.accesstransformer.TargetType;
import org.objectweb.asm.Type;

/**
 * Same answers as the wrapped {@link AccessTransformerList}, without its per-class cost. The stock list
 * rebuilds the full target set and scans every entry of the modpack for each class that gets loaded.
 *
 * <p>This runs inside class loading, so the lookup methods stick to plain loops and to classes that
 * {@link LoaderTransformCache} has already exercised before installing it.
 */
final class IndexedAccessTransformerList extends AccessTransformerList {
	private final AccessTransformerList delegate;
	private volatile Index index;

	IndexedAccessTransformerList(AccessTransformerList delegate) {
		this.delegate = delegate;
	}

	private record Index(Set<Type> targets, Map<String, List<AccessTransformer<?>>> byClassName) {
	}

	private Index index() {
		Index current = this.index;
		if (current == null) {
			current = new Index(
				Collections.unmodifiableSet(this.delegate.getTargets()),
				this.delegate.getAccessTransformers()
			);
			this.index = current;
		}
		return current;
	}

	@Override
	public void loadFromResource(String resourceName) throws URISyntaxException, IOException {
		try {
			this.delegate.loadFromResource(resourceName);
		} finally {
			this.index = null;
		}
	}

	@Override
	public void loadFromPath(Path path) throws IOException {
		try {
			this.delegate.loadFromPath(path);
		} finally {
			this.index = null;
		}
	}

	@Override
	public void loadAT(Reader reader, String originName) throws IOException {
		try {
			this.delegate.loadAT(reader, originName);
		} finally {
			this.index = null;
		}
	}

	@Override
	public Map<String, List<AccessTransformer<?>>> getAccessTransformers() {
		return this.delegate.getAccessTransformers();
	}

	@Override
	public boolean containsClassTarget(Type type) {
		return this.delegate.containsClassTarget(type);
	}

	@Override
	public Set<Type> getTargets() {
		return index().targets();
	}

	@Override
	public Map<TargetType, Map<String, AccessTransformer<?>>> getTransformersForTarget(Type type) {
		Map<TargetType, Map<String, AccessTransformer<?>>> result = new HashMap<>();
		List<AccessTransformer<?>> transformers = index().byClassName().get(type.getClassName());
		if (transformers == null) {
			return result;
		}
		for (int i = 0; i < transformers.size(); i++) {
			AccessTransformer<?> transformer = transformers.get(i);
			Map<String, AccessTransformer<?>> byName = result.get(transformer.getType());
			if (byName == null) {
				byName = new HashMap<>();
				result.put(transformer.getType(), byName);
			}
			if (byName.putIfAbsent(transformer.targetName(), transformer) != null) {
				throw new IllegalStateException("Duplicate key " + transformer.targetName());
			}
		}
		return result;
	}

	/** Target class names, for the self-check. */
	List<String> classNames() {
		return new ArrayList<>(index().byClassName().keySet());
	}
}
