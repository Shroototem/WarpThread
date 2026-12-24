package shroototem.warpthread.client.layer1;

//? if <26.3
import com.mojang.blaze3d.platform.GLX;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer1.VfsService;

/**
 * Does a few slow things that the game's client constructor needs while the mods still register their content.
 * The results only depend on the computer and on files that are already open, and the game keeps each of them
 * itself. If the constructor gets there first, it waits for the step in progress or does it on its own.
 */
public final class ClientWarmup {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final int MIN_CPUS = 4;
	private static final String VANILLA_PACK = "net.minecraft.server.packs.VanillaPackResourcesBuilder";

	private ClientWarmup() {
	}

	private interface Step {
		void run() throws ReflectiveOperationException;
	}

	public static void start() {
		if (Runtime.getRuntime().availableProcessors() < MIN_CPUS) {
			return;
		}
		ClassLoader loader = ClientWarmup.class.getClassLoader();
		Thread worker = new Thread(() -> {
			// Opens the game jar as a file system in its static initializer.
			long pack = time("vanilla resources", () -> Class.forName(VANILLA_PACK, true, loader));
			// Asks the operating system about the processor, which the graphics setup wants to know.
			//? if <26.3 {
			long processor = time("processor name", GLX::_getCpuInfo);
			//?} else {
			/*long processor = 0L;
			*///?}
			long namespaces = time("pack namespaces", () -> {
				VfsService vfs = WarpThreadRuntime.awaitVfsService();
				if (vfs != null) {
					vfs.prepareNamespaces();
				}
			});
			LOGGER.info("[WarpThread] Prepared for the client: vanilla resources {} ms, processor name {} ms, pack namespaces {} ms.",
				pack, processor, namespaces);
		}, "WarpThread-ClientWarmup");
		worker.setDaemon(true);
		worker.setContextClassLoader(loader);
		worker.start();
	}

	private static long time(String name, Step step) {
		long start = System.nanoTime();
		try {
			step.run();
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			LOGGER.debug("[WarpThread] Could not prepare {}", name, e);
		}
		return (System.nanoTime() - start) / 1_000_000L;
	}
}
