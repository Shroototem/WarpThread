package shroototem.warpthread.early;

import java.io.PrintStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReference;
import java.lang.module.ResolvedModule;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import sun.misc.Unsafe;

/**
 * Works out which mod file can see which other one, with the same result as {@link Configuration#resolveAndBind}.
 *
 * <p>Up to Java 24, Java compares every file with every pair of others, which takes many seconds with a few hundred
 * mods. An ordinary mod file sees all others from the beginning, so there is nothing left to find out for it.
 * Java 25 leaves these files out for the same reason. Everything but this one step is done by Java's own code.
 */
public final class ModuleGraph {
	private static final Unsafe UNSAFE;
	private static final MethodHandle NEW_RESOLVER;
	private static final MethodHandle RESOLVE;
	private static final MethodHandle BIND;
	private static final MethodHandle DETECT_CYCLES;
	private static final MethodHandle CHECK_HASHES;
	private static final MethodHandle CHECK_EXPORTS;
	private static final MethodHandle FIND_IN_PARENT;
	private static final MethodHandle TARGET_PLATFORM;
	private static final MethodHandle NEW_MODULE;
	private static final long SELECTED;
	private static final long PARENTS;
	private static final long GRAPH;
	private static final long MODULES;
	private static final long BY_NAME;
	private static final long PLATFORM;

	static {
		try {
			Field field = Unsafe.class.getDeclaredField("theUnsafe");
			field.setAccessible(true);
			UNSAFE = (Unsafe) field.get(null);
			MethodHandles.Lookup lookup = lookup();
			Class<?> resolver = Class.forName("java.lang.module.Resolver");
			NEW_RESOLVER = lookup.findConstructor(resolver,
				MethodType.methodType(void.class, ModuleFinder.class, List.class, ModuleFinder.class, PrintStream.class));
			RESOLVE = lookup.findVirtual(resolver, "resolve", MethodType.methodType(resolver, Collection.class));
			BIND = lookup.findVirtual(resolver, "bind", MethodType.methodType(resolver));
			DETECT_CYCLES = lookup.findVirtual(resolver, "detectCycles", MethodType.methodType(void.class));
			CHECK_HASHES = lookup.findVirtual(resolver, "checkHashes", MethodType.methodType(void.class));
			CHECK_EXPORTS = lookup.findVirtual(resolver, "checkExportSuppliers", MethodType.methodType(void.class, Map.class));
			FIND_IN_PARENT = lookup.findVirtual(resolver, "findInParent", MethodType.methodType(ResolvedModule.class, String.class));
			TARGET_PLATFORM = lookup.findVirtual(resolver, "targetPlatform", MethodType.methodType(String.class));
			NEW_MODULE = lookup.findConstructor(ResolvedModule.class,
				MethodType.methodType(void.class, Configuration.class, ModuleReference.class));
			SELECTED = offset(resolver, "nameToReference", Map.class);
			PARENTS = offset(Configuration.class, "parents", List.class);
			GRAPH = offset(Configuration.class, "graph", Map.class);
			MODULES = offset(Configuration.class, "modules", Set.class);
			BY_NAME = offset(Configuration.class, "nameToModule", Map.class);
			PLATFORM = offset(Configuration.class, "targetPlatform", String.class);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	private ModuleGraph() {
	}

	/** Whether this Java does it the slow way. */
	public static boolean isNeeded() {
		int java = Runtime.version().feature();
		return java >= 17 && java < 25;
	}

	static MethodHandles.Lookup lookup() throws ReflectiveOperationException {
		Field field = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
		return (MethodHandles.Lookup) UNSAFE.getObject(UNSAFE.staticFieldBase(field), UNSAFE.staticFieldOffset(field));
	}

	static Object get(Class<?> owner, String name, Object from) throws ReflectiveOperationException {
		return UNSAFE.getObject(from, UNSAFE.objectFieldOffset(reference(owner, name)));
	}

	static void set(Class<?> owner, String name, Object on, Object value) throws ReflectiveOperationException {
		UNSAFE.putObjectVolatile(on, UNSAFE.objectFieldOffset(reference(owner, name)), value);
	}

	static Object allocate(Class<?> type) throws InstantiationException {
		return UNSAFE.allocateInstance(type);
	}

	private static Field reference(Class<?> owner, String name) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		if (field.getType().isPrimitive()) {
			throw new NoSuchFieldException(owner.getName() + "." + name + " is not an object");
		}
		return field;
	}

	private static long offset(Class<?> owner, String name, Class<?> type) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		if (field.getType() != type) {
			throw new NoSuchFieldException(owner.getName() + "." + name + " is a " + field.getType().getName());
		}
		return UNSAFE.objectFieldOffset(field);
	}

	/** Like {@link Configuration#resolveAndBind(ModuleFinder, List, ModuleFinder, Collection)}, errors included. */
	public static Configuration resolveAndBind(ModuleFinder before, List<Configuration> parents, ModuleFinder after, Collection<String> roots) {
		if (isNeeded()) {
			try {
				return resolve(before, parents, after, roots);
			} catch (Throwable ignored) {
				// Java's own way decides below what happens with these files, and reports it if something is wrong.
			}
		}
		return Configuration.resolveAndBind(before, parents, after, roots);
	}

	static Configuration resolve(ModuleFinder before, List<Configuration> parents, ModuleFinder after, Collection<String> roots) throws Throwable {
		List<Configuration> parentList = new ArrayList<>(parents);
		if (parentList.isEmpty()) {
			throw new IllegalArgumentException("No parents");
		}
		Object resolver = NEW_RESOLVER.invoke(before, parentList, after, (PrintStream) null);
		RESOLVE.invoke(resolver, roots);
		BIND.invoke(resolver);
		DETECT_CYCLES.invoke(resolver);
		CHECK_HASHES.invoke(resolver);

		Configuration result = (Configuration) UNSAFE.allocateInstance(Configuration.class);
		Map<ResolvedModule, Set<ResolvedModule>> graph = graph(resolver, result, parentList);
		checkExports(resolver, graph, parentList);

		ResolvedModule[] modules = graph.keySet().toArray(ResolvedModule[]::new);
		Map<String, ResolvedModule> byName = new HashMap<>(modules.length * 2);
		for (ResolvedModule module : modules) {
			byName.put(module.name(), module);
		}
		UNSAFE.putObject(result, PARENTS, List.copyOf(parentList));
		UNSAFE.putObject(result, GRAPH, graph);
		UNSAFE.putObject(result, MODULES, Set.of(modules));
		UNSAFE.putObject(result, BY_NAME, Map.copyOf(byName));
		UNSAFE.putObject(result, PLATFORM, (String) TARGET_PLATFORM.invoke(resolver));
		UNSAFE.storeFence();
		return result;
	}

	@SuppressWarnings("unchecked")
	private static Map<ResolvedModule, Set<ResolvedModule>> graph(Object resolver, Configuration result, List<Configuration> parents) throws Throwable {
		Map<String, ModuleReference> selected = (Map<String, ModuleReference>) UNSAFE.getObject(resolver, SELECTED);
		Map<String, ResolvedModule> resolved = new HashMap<>(selected.size() * 2);
		for (Map.Entry<String, ModuleReference> entry : selected.entrySet()) {
			resolved.put(entry.getKey(), (ResolvedModule) NEW_MODULE.invoke(result, entry.getValue()));
		}

		// What an automatic module sees besides the other modules of this layer.
		Set<ResolvedModule> above = new HashSet<>();
		for (Configuration configuration : withParents(parents)) {
			above.addAll(configuration.modules());
		}
		Set<ResolvedModule> automatic = new HashSet<>();
		for (Collection<ResolvedModule> modules : List.of(resolved.values(), above)) {
			for (ResolvedModule module : modules) {
				if (isAutomatic(module)) {
					automatic.add(module);
				}
			}
		}

		long automaticHere = resolved.values().stream().filter(ModuleGraph::isAutomatic).count();

		Map<ResolvedModule, Set<ResolvedModule>> graph = new HashMap<>(selected.size() * 2);
		Map<ResolvedModule, Set<ResolvedModule>> passedOn = new HashMap<>();
		for (ResolvedModule module : resolved.values()) {
			Set<ResolvedModule> reads = new HashSet<>(isAutomatic(module) ? (selected.size() + above.size()) * 2 : 16);
			Set<ResolvedModule> transitive = new HashSet<>();
			for (ModuleDescriptor.Requires requires : module.reference().descriptor().requires()) {
				ResolvedModule required = resolved.get(requires.name());
				if (required == null) {
					required = (ResolvedModule) FIND_IN_PARENT.invoke(resolver, requires.name());
					if (required == null) {
						continue;
					}
					if (isAutomatic(required)) {
						for (ResolvedModule other : required.reads()) {
							if (isAutomatic(other)) {
								reads.add(other);
							}
						}
					}
				}
				reads.add(required);
				if (requires.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE)) {
					transitive.add(required);
				}
			}
			if (isAutomatic(module)) {
				reads.addAll(resolved.values());
				reads.addAll(above);
			}
			graph.put(module, reads);
			passedOn.put(module, transitive);
		}
		if (automaticHere == 1) {
			// Automatic modules pass each other on, so each one gets itself back. A single one needs another module for that.
			for (ResolvedModule module : graph.keySet()) {
				if (isAutomatic(module) && passedOn.values().stream().noneMatch(modules -> modules.contains(module))) {
					graph.get(module).remove(module);
				}
			}
		}
		if (automaticHere == graph.size()) {
			return graph;
		}

		for (Configuration configuration : withParents(parents)) {
			for (ResolvedModule module : configuration.modules()) {
				for (ModuleDescriptor.Requires requires : module.reference().descriptor().requires()) {
					if (requires.modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE)) {
						configuration.findModule(requires.name())
							.ifPresent(other -> passedOn.computeIfAbsent(module, key -> new HashSet<>()).add(other));
					}
				}
			}
		}
		for (Map.Entry<ResolvedModule, Set<ResolvedModule>> entry : graph.entrySet()) {
			if (!isAutomatic(entry.getKey())) {
				addPassedOn(entry.getValue(), passedOn, graph.keySet(), automatic);
			}
		}
		return graph;
	}

	/** A module also sees what the modules it sees pass on. Automatic ones of this layer pass on all other automatic ones. */
	private static void addPassedOn(
		Set<ResolvedModule> reads,
		Map<ResolvedModule, Set<ResolvedModule>> passedOn,
		Set<ResolvedModule> layer,
		Set<ResolvedModule> automatic
	) {
		List<ResolvedModule> open = new ArrayList<>(reads);
		boolean allAutomatic = false;
		while (!open.isEmpty()) {
			ResolvedModule next = open.remove(open.size() - 1);
			List<Set<ResolvedModule>> more = new ArrayList<>(2);
			more.add(passedOn.getOrDefault(next, Set.of()));
			if (!allAutomatic && isAutomatic(next) && layer.contains(next)) {
				allAutomatic = true;
				more.add(automatic);
			}
			for (Set<ResolvedModule> modules : more) {
				for (ResolvedModule other : modules) {
					if (reads.add(other)) {
						open.add(other);
					}
				}
			}
		}
	}

	/**
	 * Java checks for every module that no package reaches it from two others. Automatic modules all see the same
	 * packages, so one look is enough if there are no doubles at all. If there are, Java's own check decides.
	 */
	private static void checkExports(Object resolver, Map<ResolvedModule, Set<ResolvedModule>> graph, List<Configuration> parents) throws Throwable {
		Set<ResolvedModule> all = new HashSet<>(graph.keySet());
		for (Configuration configuration : withParents(parents)) {
			all.addAll(configuration.modules());
		}
		if (hasDoubles(all)) {
			CHECK_EXPORTS.invoke(resolver, graph);
			return;
		}
		Map<ResolvedModule, Set<ResolvedModule>> others = new HashMap<>();
		for (Map.Entry<ResolvedModule, Set<ResolvedModule>> entry : graph.entrySet()) {
			if (!isAutomatic(entry.getKey())) {
				others.put(entry.getKey(), entry.getValue());
			}
		}
		CHECK_EXPORTS.invoke(resolver, others);
	}

	private static boolean hasDoubles(Set<ResolvedModule> modules) {
		Set<String> names = new HashSet<>();
		Set<String> packages = new HashSet<>();
		for (ResolvedModule module : modules) {
			if (!names.add(module.name())) {
				return true;
			}
			ModuleDescriptor descriptor = module.reference().descriptor();
			if (descriptor.isAutomatic()) {
				for (String name : descriptor.packages()) {
					if (!packages.add(name)) {
						return true;
					}
				}
			} else {
				for (ModuleDescriptor.Exports export : descriptor.exports()) {
					if (!packages.add(export.source())) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** All configurations above a layer, each one once. */
	private static Set<Configuration> withParents(List<Configuration> parents) {
		Set<Configuration> found = new LinkedHashSet<>();
		List<Configuration> open = new ArrayList<>(parents);
		while (!open.isEmpty()) {
			Configuration next = open.remove(open.size() - 1);
			if (found.add(next)) {
				open.addAll(next.parents());
			}
		}
		return found;
	}

	private static boolean isAutomatic(ResolvedModule module) {
		return module.reference().descriptor().isAutomatic();
	}
}
