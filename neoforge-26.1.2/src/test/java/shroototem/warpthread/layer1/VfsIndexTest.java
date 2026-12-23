package shroototem.warpthread.layer1;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.layer0.ArenaCacheManager;
import shroototem.warpthread.layer0.BinaryHeader;
import shroototem.warpthread.layer0.FingerprintInputs;
import shroototem.warpthread.layer0.LayerState;
import shroototem.warpthread.layer0.ModpackFingerprint;
import shroototem.warpthread.layer0.ModpackFingerprinter;

class VfsIndexTest {
	private static final Logger LOGGER = LoggerFactory.getLogger(VfsIndexTest.class);

	@TempDir
	Path tempDir;

	@Test
	void buildsQueriesReadsHotAndDirectOffsetsWithMismatchedLfhExtraFields() throws IOException {
		Path modsDir = Files.createDirectories(this.tempDir.resolve("mods"));
		Path packsDir = Files.createDirectories(this.tempDir.resolve("resourcepacks"));
		Path configDir = Files.createDirectories(this.tempDir.resolve("config"));
		Path cacheDir = Files.createDirectories(this.tempDir.resolve("cache"));

		String jsonModel = "{\"parent\":\"minecraft:block/cube_all\",\"textures\":{\"all\":\"testmod:block/demo\"}}";
		String packMcmeta = "{\"pack\":{\"description\":\"demo\",\"pack_format\":55}}";
		String overlayJson = "{\"overlay\":true}";
		String storedText = "STORED-ENTRY-CONTENT-0123456789";
		byte[] pngBytes = new byte[2048];
		for (int i = 0; i < pngBytes.length; i++) {
			pngBytes[i] = (byte) ((i * 17 + 3) & 0xFF);
		}
		String upperCaseTxt = "UPPERCASE-CASE-SENSITIVE";
		String lowerCaseTxt = "lowercase-case-sensitive";
		String dataRecipe = "{\"type\":\"minecraft:crafting_shapeless\"}";

		Path modJar = modsDir.resolve("testmod-1.0.jar");
		List<ZipSpec> specs = List.of(
			new ZipSpec("pack.mcmeta", packMcmeta.getBytes(StandardCharsets.UTF_8), 8, 12, 0),
			new ZipSpec("assets/testmod/models/block/demo.json", jsonModel.getBytes(StandardCharsets.UTF_8), 8, 24, 4),
			new ZipSpec("assets/testmod/textures/block/demo.png", pngBytes, 8, 16, 0),
			new ZipSpec("assets/testmod/lang/stored.txt", storedText.getBytes(StandardCharsets.UTF_8), 0, 20, 2),
			new ZipSpec("assets/testmod/notes/Case.txt", upperCaseTxt.getBytes(StandardCharsets.UTF_8), 8, 8, 0),
			new ZipSpec("assets/testmod/notes/case.txt", lowerCaseTxt.getBytes(StandardCharsets.UTF_8), 8, 8, 0),
			new ZipSpec("data/testmod/recipe/item.json", dataRecipe.getBytes(StandardCharsets.UTF_8), 8, 10, 0),
			new ZipSpec("overlay_1/assets/testmod/models/block/over.json", overlayJson.getBytes(StandardCharsets.UTF_8), 8, 6, 0),
			new ZipSpec("com/example/TestClass.class", new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE}, 8, 4, 0),
			new ZipSpec("assets/BAD_NS/models/skip.json", "{}".getBytes(StandardCharsets.UTF_8), 8, 0, 0)
		);
		writeCustomZip(modJar, specs);

		ModpackFingerprint fp = ModpackFingerprinter.compute(new FingerprintInputs(
			"26.2", "0.20.1", "25", BinaryHeader.CURRENT_SCHEMA_VERSION, modsDir, packsDir, configDir, Set.of()
		));
		LayerState layerState = new LayerState();

		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			VfsIndexBuilder.BuildResult built = VfsIndexBuilder.build(cacheManager, fp, modsDir, packsDir, LOGGER);
			assertEquals(1, built.archiveCount());
			// .class outside assets/data must be excluded -> 9 entries retained.
			assertEquals(9, built.entryCount());
			// pack.mcmeta + demo.json + item.json + over.json + skip.json = 5 hot candidates.
			assertEquals(5, built.hotAssetCount());

			try (VfsService service = VfsService.openFromCache(cacheManager, fp, layerState, LOGGER)) {
				Integer archiveId = service.resolveArchiveId(modJar);
				assertNotNull(archiveId);

				// Class entry outside assets/data is not indexed.
				assertEquals(Optional.empty(), service.getResource(archiveId, "com/example/TestClass.class"));

				// Namespaces exclude invalid uppercase BAD_NS and are ready once prepared.
				service.prepareNamespaces();
				Set<String> clientNs = service.getNamespaces(archiveId, "", PackType.CLIENT_RESOURCES);
				assertEquals(Set.of("testmod"), clientNs);
				assertEquals(1L, service.namespaceCacheHits());
				assertEquals(Set.of("testmod"), service.getNamespaces(archiveId, "", PackType.CLIENT_RESOURCES));
				assertEquals(2L, service.namespaceCacheHits());

				assertEquals(Set.of("testmod"), service.getNamespaces(archiveId, "", PackType.SERVER_DATA));
				assertEquals(2L, service.namespaceCacheHits());
				assertEquals(Set.of("testmod"), service.getNamespaces(archiveId, "overlay_1", PackType.CLIENT_RESOURCES));

				// Hot asset read (JSON) must increment hotAssetHits and return exact bytes.
				long hotBefore = service.hotAssetHits();
				assertEquals(jsonModel, readString(service, archiveId, "assets/testmod/models/block/demo.json"));
				assertEquals(hotBefore + 1, service.hotAssetHits());

				assertEquals(packMcmeta, readString(service, archiveId, "pack.mcmeta"));
				assertEquals(overlayJson, readString(service, archiveId, "overlay_1/assets/testmod/models/block/over.json"));

				// Direct DEFLATED binary asset (PNG) with mismatched LFH extra field (16 vs CD 0).
				assertArrayEquals(pngBytes, readBytes(service, archiveId, "assets/testmod/textures/block/demo.png"));

				// Direct STORED entry with mismatched LFH extra field (20 vs CD 2).
				assertEquals(storedText, readString(service, archiveId, "assets/testmod/lang/stored.txt"));

				// Case-sensitive lookup semantics preserved.
				assertEquals(upperCaseTxt, readString(service, archiveId, "assets/testmod/notes/Case.txt"));
				assertEquals(lowerCaseTxt, readString(service, archiveId, "assets/testmod/notes/case.txt"));

				// O(1) negative lookup returns Optional.empty() (not null fallback).
				assertEquals(Optional.empty(), service.getResource(archiveId, "assets/testmod/does_not_exist.json"));

				// listResources in strict mode (FilePackResources) and relaxed mode (PathPackResources / ModNioPackResources).
				Map<Identifier, byte[]> strictListed = new LinkedHashMap<>();
				assertTrue(service.listResources(
					archiveId,
					"",
					PackType.CLIENT_RESOURCES,
					"testmod",
					"models/block",
					true,
					(id, supplier) -> strictListed.put(id, readUnchecked(supplier))
				));
				assertEquals(Set.of(Identifier.fromNamespaceAndPath("testmod", "models/block/demo.json")), strictListed.keySet());
				assertEquals(jsonModel, new String(strictListed.get(Identifier.fromNamespaceAndPath("testmod", "models/block/demo.json")), StandardCharsets.UTF_8));

				Map<Identifier, byte[]> allTestmod = new LinkedHashMap<>();
				assertTrue(service.listResources(
					archiveId,
					"",
					PackType.CLIENT_RESOURCES,
					"testmod",
					"",
					false,
					(id, supplier) -> allTestmod.put(id, readUnchecked(supplier))
				));
				// Valid lowercase Identifier paths under assets/testmod: demo.json, demo.png, stored.txt, case.txt
				// (Case.txt has uppercase 'C' so Identifier.tryBuild returns null and skips it).
				assertEquals(4, allTestmod.size());

				// Modifying the archive after launch invalidates it on refreshArchiveStates().
				Files.setLastModifiedTime(modJar, FileTime.fromMillis(Files.getLastModifiedTime(modJar).toMillis() + 5_000L));
				service.refreshArchiveStates();
				assertNull(service.resolveArchiveId(modJar));
				assertNull(service.getResource(archiveId, "assets/testmod/models/block/demo.json"));
			}

			// Verify both cache files can be cleanly deleted after closing service/arenas.
			assertTrue(cacheManager.deleteCacheFile(ArenaCacheManager.VFS_INDEX_FILE));
			assertTrue(cacheManager.deleteCacheFile(ArenaCacheManager.HOT_ASSETS_FILE));
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.VFS_INDEX_FILE)));
			assertFalse(Files.exists(cacheManager.resolve(ArenaCacheManager.HOT_ASSETS_FILE)));
		}
	}

	@Test
	void indexesExtraVanillaJarAndListsResourcesAtDirectPrefix() throws IOException {
		Path modsDir = Files.createDirectories(this.tempDir.resolve("mods-extra"));
		Path packsDir = Files.createDirectories(this.tempDir.resolve("resourcepacks-extra"));
		Path configDir = Files.createDirectories(this.tempDir.resolve("config-extra"));
		Path cacheDir = Files.createDirectories(this.tempDir.resolve("cache-extra"));
		Path vanillaDir = Files.createDirectories(this.tempDir.resolve("vanilla"));

		String blockModel = "{\"parent\":\"minecraft:block/cube_all\"}";
		String itemModel = "{\"parent\":\"minecraft:item/generated\"}";
		Path vanillaJar = vanillaDir.resolve("minecraft-26.2.jar");
		writeCustomZip(vanillaJar, List.of(
			new ZipSpec("assets/minecraft/models/block/stone.json", blockModel.getBytes(StandardCharsets.UTF_8), 8, 0, 0),
			new ZipSpec("assets/minecraft/models/item/stone.json", itemModel.getBytes(StandardCharsets.UTF_8), 8, 0, 0),
			new ZipSpec("net/minecraft/SharedConstants.class", new byte[]{1, 2, 3, 4}, 8, 0, 0)
		));

		ModpackFingerprint fp = ModpackFingerprinter.compute(new FingerprintInputs(
			"26.2", "0.20.1", "25", BinaryHeader.CURRENT_SCHEMA_VERSION, modsDir, packsDir, configDir, Set.of()
		));
		LayerState layerState = new LayerState();

		try (ArenaCacheManager cacheManager = new ArenaCacheManager(cacheDir)) {
			VfsIndexBuilder.BuildResult built = VfsIndexBuilder.build(
				cacheManager, fp, modsDir, packsDir, List.of(vanillaJar), LOGGER
			);
			assertEquals(1, built.archiveCount());
			assertEquals(2, built.entryCount());
			assertEquals(2, built.hotAssetCount());

			try (VfsService service = VfsService.openFromCache(cacheManager, fp, layerState, LOGGER)) {
				Integer archiveId = service.resolveArchiveId(vanillaJar);
				assertNotNull(archiveId);

				long hotBefore = service.hotAssetHits();
				assertEquals(blockModel, readString(service, archiveId, "assets/minecraft/models/block/stone.json"));
				assertEquals(hotBefore + 1, service.hotAssetHits());

				Map<Identifier, byte[]> listed = new LinkedHashMap<>();
				assertTrue(service.listResourcesAtPrefix(
					archiveId,
					"assets/",
					"minecraft",
					"models/block",
					(id, supplier) -> listed.put(id, readUnchecked(supplier))
				));
				Identifier stoneId = Identifier.fromNamespaceAndPath("minecraft", "models/block/stone.json");
				assertEquals(Set.of(stoneId), listed.keySet());
				assertEquals(blockModel, new String(listed.get(stoneId), StandardCharsets.UTF_8));
			}
		}
	}

	private static String readString(VfsService service, int archiveId, String path) throws IOException {
		return new String(readBytes(service, archiveId, path), StandardCharsets.UTF_8);
	}

	private static byte[] readBytes(VfsService service, int archiveId, String path) throws IOException {
		Optional<IoSupplier<InputStream>> opt = service.getResource(archiveId, path);
		assertNotNull(opt, "Expected indexed hit for " + path);
		assertTrue(opt.isPresent(), "Expected present entry for " + path);
		try (InputStream in = opt.get().get()) {
			return in.readAllBytes();
		}
	}

	private static byte[] readUnchecked(IoSupplier<InputStream> supplier) {
		try (InputStream in = supplier.get()) {
			return in.readAllBytes();
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/**
	 * Writes a valid ZIP file where each entry can specify distinct Local File Header vs Central Directory
	 * extra field lengths to verify ZipArchiveScanner reads the real LFH offset.
	 */
	private static void writeCustomZip(Path target, List<ZipSpec> specs) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		List<CdEntry> cdEntries = new ArrayList<>();

		for (ZipSpec spec : specs) {
			byte[] nameBytes = spec.name().getBytes(StandardCharsets.UTF_8);
			byte[] raw = spec.data();
			CRC32 crc = new CRC32();
			crc.update(raw);
			long crcVal = crc.getValue();

			byte[] payload = spec.method() == 8 ? deflateRaw(raw) : raw;
			int localHeaderOffset = out.size();

			ByteBuffer lfh = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
			lfh.putInt(0x04034b50);          // signature
			lfh.putShort((short) 20);        // version needed
			lfh.putShort((short) 0x0800);    // UTF-8 flag
			lfh.putShort((short) spec.method());
			lfh.putShort((short) 0);         // mod time
			lfh.putShort((short) 0);         // mod date
			lfh.putInt((int) crcVal);
			lfh.putInt(payload.length);
			lfh.putInt(raw.length);
			lfh.putShort((short) nameBytes.length);
			lfh.putShort((short) spec.lfhExtraLen());
			out.write(lfh.array());
			out.write(nameBytes);
			if (spec.lfhExtraLen() > 0) {
				out.write(new byte[spec.lfhExtraLen()]);
			}
			out.write(payload);

			cdEntries.add(new CdEntry(nameBytes, spec.method(), crcVal, payload.length, raw.length, spec.cdExtraLen(), localHeaderOffset));
		}

		int cdOffset = out.size();
		for (CdEntry cd : cdEntries) {
			ByteBuffer buf = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN);
			buf.putInt(0x02014b50);          // signature
			buf.putShort((short) 20);        // version made by
			buf.putShort((short) 20);        // version needed
			buf.putShort((short) 0x0800);    // UTF-8 flag
			buf.putShort((short) cd.method());
			buf.putShort((short) 0);         // mod time
			buf.putShort((short) 0);         // mod date
			buf.putInt((int) cd.crc());
			buf.putInt(cd.compSize());
			buf.putInt(cd.uncompSize());
			buf.putShort((short) cd.name().length);
			buf.putShort((short) cd.cdExtraLen());
			buf.putShort((short) 0);         // comment len
			buf.putShort((short) 0);         // disk number
			buf.putShort((short) 0);         // internal attrs
			buf.putInt(0);                   // external attrs
			buf.putInt(cd.localHeaderOffset());
			out.write(buf.array());
			out.write(cd.name());
			if (cd.cdExtraLen() > 0) {
				out.write(new byte[cd.cdExtraLen()]);
			}
		}
		int cdSize = out.size() - cdOffset;

		ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
		eocd.putInt(0x06054b50);
		eocd.putShort((short) 0);
		eocd.putShort((short) 0);
		eocd.putShort((short) cdEntries.size());
		eocd.putShort((short) cdEntries.size());
		eocd.putInt(cdSize);
		eocd.putInt(cdOffset);
		eocd.putShort((short) 0);
		out.write(eocd.array());

		Files.write(target, out.toByteArray());
	}

	private static byte[] deflateRaw(byte[] input) {
		Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
		try {
			deflater.setInput(input);
			deflater.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream(input.length);
			byte[] buf = new byte[4096];
			while (!deflater.finished()) {
				int n = deflater.deflate(buf);
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		} finally {
			deflater.end();
		}
	}

	private record ZipSpec(String name, byte[] data, int method, int lfhExtraLen, int cdExtraLen) {
	}

	private record CdEntry(
		byte[] name,
		int method,
		long crc,
		int compSize,
		int uncompSize,
		int cdExtraLen,
		int localHeaderOffset
	) {
	}
}
