package shroototem.warpthread.layer0;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraftforge.accesstransformer.AccessTransformer;
import net.minecraftforge.accesstransformer.parser.AccessTransformerList;
import net.minecraftforge.accesstransformer.INameHandler;
import net.minecraftforge.accesstransformer.TargetType;
import org.objectweb.asm.Type;

/**
 * Same answers as the wrapped {@link AccessTransformerList}, which goes through every entry of all mods for each
 * class that has some.
 *
 * <p>This runs inside class loading, so the lookup methods stick to plain loops and to classes that
 * {@link LoaderTransformCache} has already used before installing it.
 */
final class IndexedAccessTransformerList extends AccessTransformerList {
	private final AccessTransformerList delegate;
	private volatile Map<Type, List<AccessTransformer>> index;

	IndexedAccessTransformerList(AccessTransformerList delegate) {
		this.delegate = delegate;
	}

	private Map<Type, List<AccessTransformer>> index() {
		Map<Type, List<AccessTransformer>> current = this.index;
		if (current == null) {
			current = new HashMap<>();
			for (List<AccessTransformer> transformers : this.delegate.getAccessTransformers().values()) {
				for (AccessTransformer transformer : transformers) {
					Type type = transformer.getTarget().getASMType();
					List<AccessTransformer> known = current.get(type);
					if (known == null) {
						known = new ArrayList<>();
						current.put(type, known);
					}
					known.add(transformer);
				}
			}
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
	public void loadFromPath(Path path, String resourceName) throws IOException {
		try {
			this.delegate.loadFromPath(path, resourceName);
		} finally {
			this.index = null;
		}
	}

	//? if >=26.1.2 {
	@Override
	public void loadFromPath(Path path, String resourceName, boolean ignoreInvalid) throws IOException {
		try {
			this.delegate.loadFromPath(path, resourceName, ignoreInvalid);
		} finally {
			this.index = null;
		}
	}
	//?}

	@Override
	public void load(Path path, String resourceName, List<String> lines) {
		try {
			this.delegate.load(path, resourceName, lines);
		} finally {
			this.index = null;
		}
	}

	//? if >=26.1.2 {
	@Override
	public void load(Path path, String resourceName, List<String> lines, boolean ignoreInvalid) {
		try {
			this.delegate.load(path, resourceName, lines, ignoreInvalid);
		} finally {
			this.index = null;
		}
	}
	//?}

	@Override
	public Map<String, List<AccessTransformer>> getAccessTransformers() {
		return this.delegate.getAccessTransformers();
	}

	@Override
	public boolean containsClassTarget(Type type) {
		return this.delegate.containsClassTarget(type);
	}

	@Override
	public void setNameHandler(INameHandler nameHandler) {
		this.delegate.setNameHandler(nameHandler);
	}

	@Override
	public Map<TargetType, Map<String, AccessTransformer>> getTransformersForTarget(Type type) {
		Map<TargetType, Map<String, AccessTransformer>> result = new HashMap<>();
		List<AccessTransformer> transformers = index().get(type);
		if (transformers == null) {
			return result;
		}
		for (int i = 0; i < transformers.size(); i++) {
			AccessTransformer transformer = transformers.get(i);
			TargetType kind = transformer.getTarget().getType();
			Map<String, AccessTransformer> byName = result.get(kind);
			if (byName == null) {
				byName = new HashMap<>();
				result.put(kind, byName);
			}
			byName.put(transformer.getTarget().targetName(), transformer);
		}
		return result;
	}

	/** Whether this one answers like the original. Also loads everything the lookups need. */
	boolean agrees() {
		List<Type> types = new ArrayList<>(index().keySet());
		int step = Math.max(1, types.size() / 8);
		for (int i = 0; i < types.size(); i += step) {
			if (!this.delegate.getTransformersForTarget(types.get(i)).equals(getTransformersForTarget(types.get(i)))) {
				return false;
			}
		}
		Type unknown = Type.getObjectType("shroototem/warpthread/NotATarget");
		return this.delegate.getTransformersForTarget(unknown).equals(getTransformersForTarget(unknown))
			&& this.delegate.containsClassTarget(unknown) == containsClassTarget(unknown);
	}
}
