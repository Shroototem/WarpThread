package shroototem.warpthread.layer1;

import net.minecraft.resources.Identifier;

/** The game's names for its files, which are made and checked in different ways depending on the version. */
public final class Ids {
	private Ids() {
	}

	public static Identifier of(String namespace, String path) {
		//? if >=1.21 {
		return Identifier.fromNamespaceAndPath(namespace, path);
		//?} else
		//return new Identifier(namespace, path);
	}

	/** Whether the game takes this folder of a resource pack for a namespace. */
	public static boolean isNamespace(String name) {
		//? if >=1.20.2 {
		return Identifier.isValidNamespace(name);
		//?} else
		//return name.equals(name.toLowerCase(java.util.Locale.ROOT));
	}
}
