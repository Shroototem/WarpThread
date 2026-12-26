package shroototem.warpthread.layer0;

import cpw.mods.modlauncher.Launcher;
import cpw.mods.modlauncher.LaunchPluginHandler;
import cpw.mods.modlauncher.TransformerAuditTrail;
import cpw.mods.modlauncher.api.IEnvironment;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
//? if forge {
import net.minecraftforge.accesstransformer.AccessTransformerEngine;
import net.minecraftforge.accesstransformer.parser.AccessTransformerList;
import net.minecraftforge.fml.loading.FMLPaths;
//?} else {
/*import net.neoforged.accesstransformer.AccessTransformerEngineImpl;
//? if >=1.21.3 {
import net.neoforged.accesstransformer.AccessTransformerList;
//?} else
//import net.neoforged.accesstransformer.parser.AccessTransformerList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
*///?}
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.launch.MixinLaunchPlugin;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.service.IMixinService;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.service.modlauncher.MixinServiceModLauncher;
import shroototem.warpthread.WarpThread;

/**
 * Removes costs the loader pays again for every class: taking it apart and walking every mod's mixin configs to find
 * out that it has no mixins, and going through every mod's access changes. Which steps change a class, in which
 * order, and what they do is unchanged.
 *
 * <p>Must run before the bulk of class loading, so it is called from the mixin plugin. If the loader does not
 * look exactly as expected, nothing is touched. {@code -Dwarpthread.loaderCache=false} turns it off.
 */
public final class LoaderTransformCache {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final AtomicBoolean ATTEMPTED = new AtomicBoolean(false);
	private static final String MIXIN = "mixin";

	private static volatile IndexedMixinPlugin mixinPlugin;
	private static volatile MixinClassPrefetch mixinPrefetch;

	private LoaderTransformCache() {
	}

	/** Tells which classes mixins may change. Empty if that is not known for certain. */
	public static Optional<Predicate<String>> mixinTargets() {
		IndexedMixinPlugin plugin = mixinPlugin;
		MixinTargetIndex index = plugin == null ? null : plugin.index();
		return index == null ? Optional.empty() : Optional.of(index::mayConcern);
	}

	/** Classes served from Layer 5 bytecode cache (empty on ModLauncher). */
	public static Set<String> cachedClassNames() {
		return Set.of();
	}

	/** The record of loaded classes, or null if there is none. */
	public static ClassLoadRecorder recorder() {
		IndexedMixinPlugin plugin = mixinPlugin;
		return plugin == null ? null : plugin.recorder();
	}

	public static void install() {
		if (!ATTEMPTED.compareAndSet(false, true) || "false".equals(System.getProperty("warpthread.loaderCache"))) {
			return;
		}
		try {
			long start = System.nanoTime();
			LaunchPluginHandler handler = (LaunchPluginHandler) LoaderFields.get(Launcher.class, "launchPlugins", Launcher.INSTANCE);
			@SuppressWarnings("unchecked")
			Map<String, ILaunchPluginService> plugins =
				(Map<String, ILaunchPluginService>) LoaderFields.get(LaunchPluginHandler.class, "plugins", handler);
			if (!(plugins.get(MIXIN) instanceof MixinLaunchPlugin original)
				|| !(MixinEnvironment.getCurrentEnvironment().getActiveTransformer() instanceof IMixinTransformer transformer)) {
				return;
			}
			IndexedMixinPlugin indexed = new IndexedMixinPlugin(original, transformer);
			shareAuditTrail();
			// The name is in the map already, so the order of the steps stays the same.
			plugins.replace(MIXIN, original, indexed);
			mixinPlugin = indexed;
			prefetchMixinClasses();
			boolean accessIndexed = indexAccessTransformers();
			LOGGER.info("[WarpThread] Class loading: mixin target index on, access transformer index {} ({} ms)",
				accessIndexed ? "on" : "off", (System.nanoTime() - start) / 1_000_000L);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			LOGGER.warn("[WarpThread] Class loading shortcuts are off, the loader looks different than expected", e);
		}
	}

	private static boolean indexAccessTransformers() throws ReflectiveOperationException {
		//? if forge {
		Class<?> owner = AccessTransformerEngine.class;
		Object engine = AccessTransformerEngine.INSTANCE;
		//?} else {
		/*Class<?> owner = AccessTransformerEngineImpl.class;
		Object engine = LoaderFields.get(FMLLoader.class, "accessTransformer", null);
		if (engine == null || engine.getClass() != owner) {
			return false;
		}
		*///?}
		AccessTransformerList original = (AccessTransformerList) LoaderFields.get(owner, "masterList", engine);
		if (original.getClass() != AccessTransformerList.class) {
			return false;
		}
		IndexedAccessTransformerList indexed = new IndexedAccessTransformerList(original);
		if (!indexed.agrees()) {
			LOGGER.warn("[WarpThread] Access transformer index disagrees with the loader, leaving it off");
			return false;
		}
		LoaderFields.set(owner, "masterList", engine, indexed);
		return true;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void shareAuditTrail() throws ReflectiveOperationException {
		Object trail = Launcher.INSTANCE.environment().getProperty(IEnvironment.Keys.AUDITTRAIL.get()).orElse(null);
		if (trail == null || trail.getClass() != TransformerAuditTrail.class) {
			throw new ReflectiveOperationException("Unknown audit trail");
		}
		Map known = (Map) LoaderFields.get(TransformerAuditTrail.class, "audit", trail);
		LoaderFields.set(TransformerAuditTrail.class, "audit", trail, new SharedAuditTrail(known));
	}

	/** Starts parsing the classes that Mixin read last time. */
	private static void prefetchMixinClasses() throws ReflectiveOperationException {
		IMixinService service = MixinService.getService();
		if (service.getClass() != MixinServiceModLauncher.class) {
			return;
		}
		Field provider = MixinServiceModLauncher.class.getDeclaredField("bytecodeProvider");
		provider.setAccessible(true);
		MixinClassPrefetch prefetch = new MixinClassPrefetch(service.getBytecodeProvider());
		prefetch.start(MixinClassPrefetch.read(cacheFile()), Runtime.getRuntime().availableProcessors());
		provider.set(service, prefetch);
		mixinPrefetch = prefetch;
	}

	private static Path cacheFile() {
		return FMLPaths.GAMEDIR.get().toAbsolutePath().normalize().resolve(".cache").resolve(WarpThread.MOD_ID)
			.resolve(MixinClassPrefetch.FILE);
	}

	/** Remembers what Mixin read in this start for the next one. */
	public static void saveMixinClasses() {
		MixinClassPrefetch prefetch = mixinPrefetch;
		if (prefetch == null) {
			return;
		}
		prefetch.stop();
		List<String> keys = prefetch.requested();
		try {
			if (!keys.equals(MixinClassPrefetch.read(cacheFile()))) {
				MixinClassPrefetch.write(cacheFile(), keys);
			}
		} catch (IOException e) {
			LOGGER.warn("[WarpThread] Could not save the list of classes Mixin reads: {}", e.toString());
		}
	}
}
