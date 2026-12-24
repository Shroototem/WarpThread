package shroototem.warpthread.layer1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import cpw.mods.jarhandling.SecureJar;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import net.minecraftforge.securemodules.SecureModuleClassLoader;
import net.minecraftforge.securemodules.SecureModuleFinder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ResourceLookupFilterTest {
	private static final List<String> QUESTIONS = List.of(
		"META-INF/services/some.Service", "data/shared/file.json", "data/mod3/only.json", "data/mod3", "data/mod3/", "data",
		"data/nobody/has.json", "root.txt", "/root.txt", "data//shared/file.json", "data/./shared/file.json", "versioned/file.txt",
		"META-INF/versions/9/versioned/file.txt", "META-INF/MANIFEST.MF", "ümlaut/ß.json", "no/such/Type.class"
	);

	private static SecureJar jar(Path dir, String name, boolean multiRelease, String... files) throws IOException {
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
				jar.write((file.startsWith("META-INF/services/") ? "# " + name : name).getBytes(StandardCharsets.UTF_8));
				jar.closeEntry();
			}
		}
		return SecureJar.from(path);
	}

	private static SecureModuleClassLoader loader(List<SecureJar> jars) {
		SecureModuleFinder finder = SecureModuleFinder.of(jars);
		Configuration configuration = ModuleLayer.boot().configuration()
			.resolve(finder, ModuleFinder.of(), jars.stream().map(SecureJar::name).toList());
		return new SecureModuleClassLoader("test", null, configuration, List.of(ModuleLayer.boot()));
	}

	@Test
	void findsTheSameFiles(@TempDir Path dir) throws Exception {
		List<SecureJar> jars = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			jars.add(jar(dir, "mod" + i, false, "data/shared/file.json", "data/mod" + i + "/only.json", "META-INF/services/some.Service"));
		}
		jars.add(jar(dir, "many", true, "root.txt", "versioned/file.txt", "META-INF/versions/9/versioned/file.txt", "ümlaut/ß.json"));
		SecureModuleClassLoader loader = loader(jars);
		List<List<URL>> before = answers(loader);
		assertEquals(jars.size(), ResourceLookupFilter.install(loader, 2, 1));
		assertEquals(before, answers(loader));
	}

	private static List<List<URL>> answers(SecureModuleClassLoader loader) throws IOException {
		List<List<URL>> answers = new ArrayList<>();
		for (String question : QUESTIONS) {
			answers.add(Collections.list(loader.getResources(question)));
			answers.add(Collections.singletonList(loader.getResource(question)));
		}
		return answers;
	}

	@Test
	void leavesJarsWithUnusualNamesAlone(@TempDir Path dir) throws Exception {
		assertEquals(0, ResourceLookupFilter.install(loader(List.of(jar(dir, "odd", false, "a//b.txt"))), 1, 1));
		assertNull(ResourceLookupFilter.jarOf(URI.create("file:///nowhere.jar")));
		assertNull(ResourceLookupFilter.jarOf(null));
	}
}
