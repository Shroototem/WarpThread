package shroototem.warpthread.early;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.module.Configuration;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleDescriptor.Requires.Modifier;
import java.lang.module.ModuleFinder;
import java.lang.module.ModuleReader;
import java.lang.module.ModuleReference;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

class ModuleGraphTest {
	/** Layers of ordinary and real modules on top of each other, some of which Java has to refuse. */
	@Test
	void matchesJavaForRandomModules() {
		int refused = 0;
		for (int seed = 0; seed < 3_000; seed++) {
			Random random = new Random(seed);
			List<Configuration> parents = List.of(ModuleLayer.boot().configuration());
			List<String> above = new ArrayList<>(List.of("java.logging", "java.xml"));
			for (int layer = 0, layers = 1 + random.nextInt(3); layer < layers; layer++) {
				List<ModuleDescriptor> modules = modules(random, "layer" + layer + ".m", above);
				ModuleFinder finder = finder(modules);
				List<String> roots = modules.stream().map(ModuleDescriptor::name).toList();
				List<Configuration> from = parents;
				Configuration expected;
				try {
					expected = Configuration.resolveAndBind(finder, from, ModuleFinder.of(), roots);
				} catch (RuntimeException e) {
					assertThrows(e.getClass(), () -> ModuleGraph.resolve(finder, from, ModuleFinder.of(), roots), "seed " + seed);
					refused++;
					break;
				}
				Configuration actual;
				try {
					actual = ModuleGraph.resolve(finder, from, ModuleFinder.of(), roots);
				} catch (Throwable e) {
					throw new AssertionError("seed " + seed, e);
				}
				assertEquals(links(expected), links(actual), "seed " + seed);
				assertEquals(expected.parents(), actual.parents());
				for (String root : roots) {
					assertEquals(actual, actual.findModule(root).orElseThrow().configuration());
				}
				parents = List.of(expected);
				above.addAll(roots);
			}
		}
		assertEquals(true, refused > 20, "Too few refused: " + refused);
	}

	/** What every module sees. Newer Java no longer lists a module itself here, which makes no difference. */
	private static Map<String, Set<String>> links(Configuration configuration) {
		Map<String, Set<String>> links = new TreeMap<>();
		configuration.modules().forEach(module -> {
			Set<String> names = new TreeSet<>();
			module.reads().forEach(other -> names.add(other.name()));
			names.remove(module.name());
			links.put(module.name(), names);
		});
		return links;
	}

	private static List<ModuleDescriptor> modules(Random random, String prefix, List<String> above) {
		List<ModuleDescriptor> modules = new ArrayList<>();
		List<String> names = new ArrayList<>(above);
		int style = random.nextInt(4);
		for (int i = 0, count = 1 + random.nextInt(9); i < count; i++) {
			String name = prefix + i;
			boolean automatic = style == 0 || style != 1 && random.nextInt(3) > 0;
			String shared = random.nextInt(120) == 0 ? "shared" : name + ".open";
			ModuleDescriptor.Builder builder = automatic ? ModuleDescriptor.newAutomaticModule(name) : ModuleDescriptor.newModule(name);
			builder.packages(Set.of(shared, name + ".inside"));
			if (!automatic) {
				builder.requires(Set.of(Modifier.MANDATED), "java.base");
				if (random.nextBoolean()) {
					builder.exports(shared);
				} else {
					builder.exports(shared, Set.of(names.get(random.nextInt(names.size()))));
				}
				for (String other : names) {
					if (random.nextInt(4) == 0) {
						builder.requires(switch (random.nextInt(4)) {
							case 0 -> Set.of();
							case 1 -> Set.of(Modifier.STATIC);
							default -> Set.of(Modifier.TRANSITIVE);
						}, other);
					}
				}
				if (random.nextInt(60) == 0) {
					builder.requires("missing");
				}
				if (random.nextInt(60) == 0) {
					builder.uses("nowhere.Service");
				}
			}
			modules.add(builder.build());
			names.add(name);
		}
		return modules;
	}

	private static ModuleFinder finder(Collection<ModuleDescriptor> modules) {
		Map<String, ModuleReference> found = new LinkedHashMap<>();
		for (ModuleDescriptor module : modules) {
			found.put(module.name(), new ModuleReference(module, URI.create("test:/" + module.name())) {
				@Override
				public ModuleReader open() {
					throw new UnsupportedOperationException();
				}
			});
		}
		return new ModuleFinder() {
			@Override
			public Optional<ModuleReference> find(String name) {
				return Optional.ofNullable(found.get(name));
			}

			@Override
			public Set<ModuleReference> findAll() {
				return new HashSet<>(found.values());
			}
		};
	}
}
