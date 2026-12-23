package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModpackFingerprinterTest {
	@TempDir
	Path tempDir;

	@Test
	void identicalInputsProduceIdenticalFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path modJar = mods.resolve("example-mod.jar");
		Files.write(modJar, new byte[]{1, 2, 3, 4});
		Files.setLastModifiedTime(modJar, FileTime.fromMillis(1_700_000_000_000L));

		Path packZip = packs.resolve("custom-pack.zip");
		Files.write(packZip, new byte[]{5, 6, 7});
		Files.setLastModifiedTime(packZip, FileTime.fromMillis(1_700_000_001_000L));

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of());
		ModpackFingerprint first = ModpackFingerprinter.compute(inputs);
		ModpackFingerprint second = ModpackFingerprinter.compute(inputs);

		assertEquals(first, second);
		assertEquals(32, first.toHex().length());
	}

	@Test
	void changingMockJarSizeInvalidatesFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path modJar = mods.resolve("alpha.jar");
		long fixedTime = 1_700_000_000_000L;
		Files.write(modJar, new byte[]{1, 2, 3, 4});
		Files.setLastModifiedTime(modJar, FileTime.fromMillis(fixedTime));

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of());
		ModpackFingerprint before = ModpackFingerprinter.compute(inputs);

		Files.write(modJar, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
		Files.setLastModifiedTime(modJar, FileTime.fromMillis(fixedTime));

		ModpackFingerprint after = ModpackFingerprinter.compute(inputs);
		assertNotEquals(before, after);
	}

	@Test
	void changingMockJarTimestampWithSameSizeInvalidatesFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path modJar = mods.resolve("beta.jar");
		Files.write(modJar, new byte[]{10, 20, 30, 40});
		Files.setLastModifiedTime(modJar, FileTime.fromMillis(1_700_000_000_000L));

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of());
		ModpackFingerprint before = ModpackFingerprinter.compute(inputs);

		Files.setLastModifiedTime(modJar, FileTime.fromMillis(1_700_000_005_000L));

		ModpackFingerprint after = ModpackFingerprinter.compute(inputs);
		assertNotEquals(before, after);
	}

	@Test
	void addingOrModifyingResourcePackInvalidatesFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of());
		ModpackFingerprint empty = ModpackFingerprinter.compute(inputs);

		Path pack = packs.resolve("assets.zip");
		Files.write(pack, new byte[]{9, 9, 9});
		Files.setLastModifiedTime(pack, FileTime.fromMillis(1_700_000_000_000L));
		ModpackFingerprint added = ModpackFingerprinter.compute(inputs);
		assertNotEquals(empty, added);

		Files.setLastModifiedTime(pack, FileTime.fromMillis(1_700_000_009_000L));
		ModpackFingerprint touched = ModpackFingerprinter.compute(inputs);
		assertNotEquals(added, touched);
	}

	@Test
	void versionAndSchemaChangesInvalidateFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		ModpackFingerprint base = ModpackFingerprinter.compute(
			new FingerprintInputs("26.2", "0.20.1", "25", 1, mods, packs, config, Set.of())
		);
		assertNotEquals(base, ModpackFingerprinter.compute(
			new FingerprintInputs("26.3", "0.20.1", "25", 1, mods, packs, config, Set.of())
		));
		assertNotEquals(base, ModpackFingerprinter.compute(
			new FingerprintInputs("26.2", "0.20.2", "25", 1, mods, packs, config, Set.of())
		));
		assertNotEquals(base, ModpackFingerprinter.compute(
			new FingerprintInputs("26.2", "0.20.1", "25.0.5", 1, mods, packs, config, Set.of())
		));
		assertNotEquals(base, ModpackFingerprinter.compute(
			new FingerprintInputs("26.2", "0.20.1", "25", 2, mods, packs, config, Set.of())
		));
	}

	@Test
	void onlyMixinPluginConfigChangesAffectFingerprint() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path pluginConfig = config.resolve("examplemod.json");
		Path unrelatedConfig = config.resolve("unrelated.toml");
		Files.writeString(pluginConfig, "{\"opt\":true}", StandardCharsets.UTF_8);
		Files.writeString(unrelatedConfig, "flag = true", StandardCharsets.UTF_8);

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of("examplemod"));
		ModpackFingerprint baseline = ModpackFingerprinter.compute(inputs);

		// Changing unrelated config must NOT invalidate fingerprint.
		Files.writeString(unrelatedConfig, "flag = false", StandardCharsets.UTF_8);
		assertEquals(baseline, ModpackFingerprinter.compute(inputs));

		// Changing config belonging to a mod with IMixinConfigPlugin MUST invalidate fingerprint.
		Files.writeString(pluginConfig, "{\"opt\":false}", StandardCharsets.UTF_8);
		assertNotEquals(baseline, ModpackFingerprinter.compute(inputs));
	}

	@Test
	void runtimeStateFilesUnderModConfigAreIgnored() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));
		Path modSubDir = Files.createDirectories(config.resolve("fancymenu"));

		Path stableConfig = modSubDir.resolve("options.json");
		Path dbFile = modSubDir.resolve("user_variables.db");
		Path txtFile = modSubDir.resolve("legacy_checklist.txt");
		Path datFile = config.resolve("fancymenu-state.dat");
		Files.writeString(stableConfig, "{\"a\":1}", StandardCharsets.UTF_8);
		Files.writeString(dbFile, "v1", StandardCharsets.UTF_8);
		Files.writeString(txtFile, "check1", StandardCharsets.UTF_8);
		Files.writeString(datFile, "state1", StandardCharsets.UTF_8);

		FingerprintInputs inputs = baseInputs(mods, packs, config, Set.of("fancymenu"));
		ModpackFingerprint baseline = ModpackFingerprinter.compute(inputs);

		// Mutating runtime state files (.db, .txt, .dat) must NOT churn the fingerprint.
		Files.writeString(dbFile, "v2_updated", StandardCharsets.UTF_8);
		Files.writeString(txtFile, "check2_updated", StandardCharsets.UTF_8);
		Files.writeString(datFile, "state2_updated", StandardCharsets.UTF_8);
		assertEquals(baseline, ModpackFingerprinter.compute(inputs));

		// Mutating an actual config file (.json) still invalidates.
		Files.writeString(stableConfig, "{\"a\":2}", StandardCharsets.UTF_8);
		assertNotEquals(baseline, ModpackFingerprinter.compute(inputs));
	}

	@Test
	void warpThreadJarChangesInModsAreIgnored() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path otherMod = mods.resolve("examplemod.jar");
		Files.write(otherMod, new byte[]{1, 2, 3, 4});
		Files.setLastModifiedTime(otherMod, FileTime.fromMillis(1_700_000_000_000L));

		FingerprintInputs inputs = baseInputs(mods, null, null, Set.of());
		ModpackFingerprint baseline = ModpackFingerprinter.compute(inputs);

		Path wtJar = mods.resolve("warpthread-neoforge-1.0.0.jar");
		Files.write(wtJar, new byte[]{5, 6, 7});
		Files.setLastModifiedTime(wtJar, FileTime.fromMillis(1_700_000_001_000L));
		assertEquals(baseline, ModpackFingerprinter.compute(inputs));

		Files.write(wtJar, new byte[]{5, 6, 7, 8, 9, 10});
		Files.setLastModifiedTime(wtJar, FileTime.fromMillis(1_700_000_009_000L));
		assertEquals(baseline, ModpackFingerprinter.compute(inputs));

		Path wtUpper = mods.resolve("WarpThread-2.0.0.JAR");
		Files.write(wtUpper, new byte[]{42});
		assertEquals(baseline, ModpackFingerprinter.compute(inputs));
	}

	@Test
	void nullResourcePacksAndConfigDirsIgnoreNonModChanges() throws IOException {
		Path mods = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packs = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path config = Files.createDirectories(this.tempDir.resolve("config"));

		Path modJar = mods.resolve("alpha.jar");
		Files.write(modJar, new byte[]{1, 2, 3});
		Files.setLastModifiedTime(modJar, FileTime.fromMillis(1_700_000_000_000L));

		FingerprintInputs modListOnly = new FingerprintInputs(
			"26.1.2", "neoforge-26.1.2.130", "25", BinaryHeader.CURRENT_SCHEMA_VERSION,
			mods, null, null, Set.of()
		);
		ModpackFingerprint baseline = ModpackFingerprinter.compute(modListOnly);

		Files.write(packs.resolve("new-pack.zip"), new byte[]{9, 9, 9});
		Files.writeString(config.resolve("examplemod.json"), "{\"changed\":true}", StandardCharsets.UTF_8);
		assertEquals(baseline, ModpackFingerprinter.compute(modListOnly));

		// Adding a real mod JAR still invalidates.
		Files.write(mods.resolve("beta.jar"), new byte[]{4, 5, 6});
		assertNotEquals(baseline, ModpackFingerprinter.compute(modListOnly));
	}

	@Test
	void fingerprintPersistenceRoundTrip() throws IOException {
		ModpackFingerprint original = new ModpackFingerprint(0x0123456789ABCDEFL, 0xFEDCBA9876543210L);
		Path file = this.tempDir.resolve("fingerprint.dat");
		original.save(file);

		Optional<ModpackFingerprint> loaded = ModpackFingerprint.load(file);
		assertTrue(loaded.isPresent());
		assertEquals(original, loaded.get());
		assertEquals(original, ModpackFingerprint.fromHex(original.toHex()));
	}

	private static FingerprintInputs baseInputs(Path mods, Path packs, Path config, Set<String> pluginMods) {
		return new FingerprintInputs(
			"26.2",
			"0.20.1",
			"25.0.5",
			BinaryHeader.CURRENT_SCHEMA_VERSION,
			mods,
			packs,
			config,
			pluginMods
		);
	}
}
