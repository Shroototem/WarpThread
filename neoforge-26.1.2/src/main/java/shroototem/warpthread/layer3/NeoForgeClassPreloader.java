package shroototem.warpthread.layer3;

import java.lang.annotation.ElementType;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.neoforgespi.language.ModFileScanData;
import org.objectweb.asm.Type;
import org.slf4j.Logger;

public final class NeoForgeClassPreloader {
	private static final String MOD_ANNOTATION = "Lnet/neoforged/fml/common/Mod;";
	private static final String SUBSCRIBER_ANNOTATION = "Lnet/neoforged/fml/common/EventBusSubscriber;";

	private static final List<String> CORE_CLASSES = List.of(
		"net.minecraft.world.level.block.Blocks",
		"net.minecraft.world.item.Items",
		"net.minecraft.world.entity.EntityType",
		"net.minecraft.core.registries.BuiltInRegistries",
		"net.minecraft.world.item.CreativeModeTabs",
		"net.minecraft.world.level.block.state.StateDefinition",
		"net.minecraft.world.level.block.state.BlockState",
		"net.minecraft.client.Minecraft",
		"net.minecraft.client.renderer.GameRenderer",
		"net.minecraft.client.renderer.LevelRenderer",
		"net.minecraft.client.resources.model.ModelManager",
		"net.minecraft.client.resources.model.ModelBakery",
		"net.minecraft.client.resources.model.sprite.AtlasManager",
		"net.minecraft.client.gui.font.FontManager",
		"net.minecraft.client.sounds.SoundManager",
		"net.minecraft.client.renderer.ShaderManager",
		"net.minecraft.client.gui.Gui",
		"net.minecraft.client.gui.screens.TitleScreen",
		"net.minecraft.client.renderer.entity.EntityRenderDispatcher",
		"net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher",
		"net.minecraft.client.particle.ParticleEngine",
		"net.minecraft.client.renderer.texture.SpriteLoader",
		"net.minecraft.client.renderer.texture.TextureAtlas"
	);

	private final AtomicBoolean started = new AtomicBoolean(false);
	private final AtomicBoolean stopRequested = new AtomicBoolean(false);
	private final LongAdder loadedCount = new LongAdder();
	private final LongAdder skippedCount = new LongAdder();
	private final AtomicLong startNanos = new AtomicLong(0L);
	private final AtomicLong endNanos = new AtomicLong(0L);
	private final List<Thread> workers = new ArrayList<>();
	private volatile int totalCandidates;
	private volatile boolean disabledLowCores;

	public void startAsync(Logger logger) {
		if (!this.started.compareAndSet(false, true)) {
			return;
		}
		int cpus = Runtime.getRuntime().availableProcessors();
		if (cpus < 4) {
			this.disabledLowCores = true;
			return;
		}

		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = NeoForgeClassPreloader.class.getClassLoader();
		}
		final ClassLoader targetLoader = loader;
		final String[] classNames = collectStartupClasses();
		this.totalCandidates = classNames.length;
		if (classNames.length == 0) {
			return;
		}

		int threads = Math.min(8, Math.max(2, cpus - 2));
		AtomicInteger cursor = new AtomicInteger(0);
		AtomicInteger activeWorkers = new AtomicInteger(threads);
		this.startNanos.set(System.nanoTime());

		synchronized (this.workers) {
			for (int i = 0; i < threads; i++) {
				Thread worker = new Thread(() -> {
					try {
						while (!this.stopRequested.get()) {
							int idx = cursor.getAndIncrement();
							if (idx >= classNames.length) {
								break;
							}
							String name = classNames[idx];
							try {
								// initialize = false: only loads & links class bytes, ZERO <clinit> side effects or deadlocks.
								Class.forName(name, false, targetLoader);
								this.loadedCount.increment();
							} catch (Throwable _) {
								this.skippedCount.increment();
							}
						}
					} finally {
						if (activeWorkers.decrementAndGet() == 0) {
							this.endNanos.set(System.nanoTime());
							logger.info(
								"[WarpThread] Layer 3 class preload finished in {} ms (loaded={}, skipped={}, total={}).",
								String.format(Locale.ROOT, "%.1f", elapsedMillis()),
								this.loadedCount.sum(),
								this.skippedCount.sum(),
								classNames.length
							);
						}
					}
				}, "WarpThread-ClassPreload-" + (i + 1));
				worker.setDaemon(true);
				worker.setPriority(Thread.NORM_PRIORITY - 1);
				worker.setContextClassLoader(targetLoader);
				this.workers.add(worker);
				worker.start();
			}
		}

		logger.info("[WarpThread] Layer 3 class preload started ({} classes on {} threads).",
			classNames.length, threads);
	}

	public void stop() {
		this.stopRequested.set(true);
		synchronized (this.workers) {
			this.workers.clear();
		}
	}

	public double elapsedMillis() {
		long start = this.startNanos.get();
		if (start == 0L) {
			return 0.0;
		}
		long end = this.endNanos.get();
		return Math.max(0L, (end > 0L ? end : System.nanoTime()) - start) / 1_000_000.0;
	}

	public String formatStats() {
		if (this.disabledLowCores) {
			return "Layer 3 Class Preload  : disabled (<4 logical CPUs)";
		}
		if (!this.started.get()) {
			return "Layer 3 Class Preload  : inactive";
		}
		return String.format(
			Locale.ROOT,
			"Layer 3 Class Preload  : loaded=%d, skipped=%d, total=%d, elapsedMs=%.1f",
			this.loadedCount.sum(),
			this.skippedCount.sum(),
			this.totalCandidates,
			elapsedMillis()
		);
	}

	private static String[] collectStartupClasses() {
		Set<String> names = new LinkedHashSet<>(CORE_CLASSES);
		try {
			FMLLoader fmlLoader = FMLLoader.getCurrentOrNull();
			LoadingModList modList = fmlLoader != null ? fmlLoader.getLoadingModList() : null;
			if (modList != null) {
				for (ModFileInfo fileInfo : modList.getModFiles()) {
					if (fileInfo == null || fileInfo.getFile() == null) {
						continue;
					}
					ModFileScanData scanData = fileInfo.getFile().getScanResult();
					if (scanData == null) {
						continue;
					}
					for (ModFileScanData.AnnotationData ann : scanData.getAnnotations()) {
						if (ann == null || ann.targetType() != ElementType.TYPE || ann.annotationType() == null) {
							continue;
						}
						String desc = ann.annotationType().getDescriptor();
						boolean isMod = MOD_ANNOTATION.equals(desc);
						boolean isSubscriber = SUBSCRIBER_ANNOTATION.equals(desc);
						if (!isMod && !isSubscriber) {
							continue;
						}
						if (isDedicatedServerOnly(ann)) {
							continue;
						}
						Type clazz = ann.clazz();
						if (clazz == null) {
							continue;
						}
						String className = clazz.getClassName();
						if (className != null && !shouldSkipClass(className)) {
							names.add(className);
						}
					}
				}
			}
		} catch (Throwable _) {
			// Best-effort scan; core classes still preload.
		}
		return names.toArray(new String[0]);
	}

	private static boolean isDedicatedServerOnly(ModFileScanData.AnnotationData ann) {
		Map<String, Object> data = ann.annotationData();
		if (data == null || data.isEmpty()) {
			return false;
		}
		Object distObj = data.get("dist");
		if (distObj == null) {
			distObj = data.get("value");
		}
		if (distObj == null) {
			return false;
		}
		String s = distObj.toString();
		return s.contains("DEDICATED_SERVER") && !s.contains("CLIENT");
	}

	private static boolean shouldSkipClass(String className) {
		if (className.isBlank()) {
			return true;
		}
		return className.contains("Mixin")
			|| className.contains(".mixin.")
			|| className.contains(".mixins.")
			|| className.contains("Datagen")
			|| className.contains("DataGen")
			|| className.startsWith("net.neoforged.neoforge.data.");
	}
}
