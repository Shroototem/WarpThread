package shroototem.warpthread.layer0;

import java.nio.file.Path;
import java.util.Set;

public record FingerprintInputs(
	String minecraftVersion,
	String loaderVersion,
	String javaVersion,
	int schemaVersion,
	Path modsDir,
	Path resourcePacksDir,
	Path configDir,
	Set<String> mixinPluginModIds
) {
}
