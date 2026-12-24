package shroototem.warpthread.layer1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import net.neoforged.fml.classloading.JarContentsModule;
import net.neoforged.fml.classloading.JarContentsModuleFinder;
import net.neoforged.fml.classloading.ModuleClassLoader;
import net.neoforged.fml.jarcontents.JarContents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResourceLookupFilterTest {
	private static final String SERVICE = "META-INF/services/some.Service";
	private static final List<String> QUESTIONS = List.of(
		SERVICE, "data/shared/file.json", "data/mod3/only.json", "data/mod3", "data/mod3/", "data/nobody/has.json", "root.txt",
		"/root.txt", "data//shared/file.json", "data\\shared\\file.json", "versioned/file.txt", "META-INF/versions/9/versioned/file.txt",
		"META-INF/MANIFEST.MF", "", "ümlaut/ß.json", "no/such/Type.class"
	);

	private static Path jar(Path dir, String name, boolean multiRelease, String... files) throws IOException {
		Path path = dir.resolve(name + ".jar");
		Manifest manifest = new Manifest();
		manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
		manifest.getMainAttributes().putValue("Automatic-Module-Name", name);
		if (multiRelease) {
			manifest.getMainAttributes().put(Attributes.Name.MULTI_RELEASE, "true");
		}
		try (OutputStream out = Files.newOutputStream(path); JarOutputStream jar = new JarOutputStream(out, manifest)) {
			for (String file : files) {
				jar.putNextEntry(new JarEntry(file));
				if (!file.endsWith("/")) {
					jar.write((file.startsWith("META-INF/services/") ? "# " + name : name).getBytes(StandardCharsets.UTF_8));
				}
				jar.closeEntry();
			}
		}
		return path;
	}

	private static ModuleClassLoader loader(List<Path> jars) throws IOException {
		List<JarContentsModule> modules = new ArrayList<>();
		for (Path jar : jars) {
			modules.add(new JarContentsModule(JarContents.ofPath(jar)));
		}
		JarContentsModuleFinder finder = new JarContentsModuleFinder(modules);
		Configuration configuration = ModuleLayer.boot().configuration()
			.resolve(finder, ModuleFinder.of(), modules.stream().map(JarContentsModule::moduleName).toList());
		return new ModuleClassLoader("test", configuration, List.of(ModuleLayer.boot()));
	}

	private static String answer(ClassLoader loader, String name) throws IOException {
		try {
			URL one = loader.getResource(name);
			return one + " " + Collections.list(loader.getResources(name));
		} catch (IllegalArgumentException e) {
			return e.toString();
		}
	}

	@Test
	void givesTheSameAnswersAsTheLoader(@TempDir Path dir) throws Exception {
		List<Path> jars = new ArrayList<>();
		for (int i = 0; i < 12; i++) {
			jars.add(jar(dir, "mod" + i, false, "data/", "data/mod" + i + "/", "data/mod" + i + "/only.json",
				"data/shared/file.json", i % 3 == 0 ? SERVICE : "other" + i, i == 5 ? "root.txt" : "other/" + i, "ümlaut/ß.json"));
		}
		jars.add(jar(dir, "layered", true, "META-INF/versions/9/versioned/file.txt"));
		try (ModuleClassLoader stock = loader(jars); ModuleClassLoader filtered = loader(jars)) {
			assertEquals(jars.size(), ResourceLookupFilter.install(filtered, 3, 1));
			assertEquals(0, ResourceLookupFilter.install(filtered, 1, 1));
			for (String question : QUESTIONS) {
				assertEquals(answer(stock, question), answer(filtered, question), question);
			}
			assertTrue(answer(filtered, "versioned/file.txt").contains("layered"));
			assertThrows(IllegalArgumentException.class, () -> filtered.getResource("data/../root.txt"));
			try (var in = filtered.getResourceAsStream("root.txt")) {
				assertEquals("mod5", new String(in.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
	}

	@Test
	void leavesSmallSetsAlone(@TempDir Path dir) throws Exception {
		try (ModuleClassLoader loader = loader(List.of(jar(dir, "single", false, "a/b")))) {
			assertEquals(0, ResourceLookupFilter.install(loader, 1, 2));
		}
	}

	@Test
	void neverDeniesAFileAndRulesOutMostOthers(@TempDir Path dir) throws IOException {
		String[] files = Stream.iterate(0, i -> i + 1).limit(5000).map(i -> "assets/test/textures/item_" + i + ".png").toArray(String[]::new);
		try (JarFile jar = new JarFile(jar(dir, "big", false, files).toFile(), false, ZipFile.OPEN_READ, JarFile.runtimeVersion())) {
			JarNameFilter filter = JarNameFilter.of(jar);
			int wrong = 0;
			for (String file : files) {
				assertTrue(filter.mayContain(file));
				wrong += filter.mayContain(file.replace("item", "block")) ? 1 : 0;
			}
			assertTrue(wrong < files.length / 20, "wrong guesses: " + wrong);
		}
	}

	@Test
	void recognizesNamesTheJarWouldChange() {
		assertTrue(FilteredModuleReader.checkPlain("a/b.c/..d/.e"));
		for (String name : List.of("", "/a", "a/", "a//b", "a\\b", "./a", "a/.", "..", "a/../b")) {
			assertFalse(FilteredModuleReader.checkPlain(name), name);
		}
	}
}
