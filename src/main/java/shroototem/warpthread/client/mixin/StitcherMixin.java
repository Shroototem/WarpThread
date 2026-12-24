package shroototem.warpthread.client.mixin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.renderer.texture.Stitcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.WarpThreadRuntime;
import shroototem.warpthread.layer0.LayerId;
import shroototem.warpthread.layer2.AtlasCacheService;
import shroototem.warpthread.layer2.SkylineRectPacker;

@Mixin(Stitcher.class)
public abstract class StitcherMixin<T extends Stitcher.Entry> {
	@Shadow
	@Final
	private int mipLevel;

	@Shadow
	@Final
	private int maxWidth;

	@Shadow
	@Final
	private int maxHeight;

	//? if >=1.21.11 {
	@Shadow
	@Final
	private int padding;
	//?} else {
	/*@Unique
	private final int padding = 0;
	*///?}

	@Shadow
	private int storageX;

	@Shadow
	private int storageY;

	@Unique
	private final List<SkylineRectPacker.Item<T>> warpthread$items = new ArrayList<>();

	@Unique
	private List<SkylineRectPacker.Item<T>> warpthread$packedItems;

	@Unique
	private SkylineRectPacker.PackResult warpthread$packedResult;

	@Unique
	private static int warpthread$smallestFittingMinTexel(int input, int maxMipLevel) {
		return ((input >> maxMipLevel) + ((input & ((1 << maxMipLevel) - 1)) == 0 ? 0 : 1)) << maxMipLevel;
	}

	@Inject(method = "registerSprite", at = @At("HEAD"))
	private void warpthread$onRegisterSprite(T entry, CallbackInfo ci) {
		int w = warpthread$smallestFittingMinTexel(entry.width() + this.padding * 2, this.mipLevel);
		int h = warpthread$smallestFittingMinTexel(entry.height() + this.padding * 2, this.mipLevel);
		this.warpthread$items.add(new SkylineRectPacker.Item<>(entry, w, h));
	}

	@Inject(method = "stitch", at = @At("HEAD"), cancellable = true)
	private void warpthread$fastStitch(CallbackInfo ci) {
		if (!WarpThreadRuntime.layerState().isEnabled(LayerId.LAYER_2_ATLAS) || this.warpthread$items.size() < 32) {
			this.warpthread$packedResult = null;
			return;
		}
		@SuppressWarnings("unchecked")
		SkylineRectPacker.Item<T>[] items = this.warpthread$items.toArray(new SkylineRectPacker.Item[0]);
		// Large atlases hold tens of thousands of sprites. The parallel sort is stable as well, so the order is the same.
		Arrays.parallelSort(items,
			Comparator.<SkylineRectPacker.Item<T>>comparingInt(it -> -it.height())
				.thenComparingInt(it -> -it.width())
				.thenComparing(it -> it.entry().name())
		);
		List<SkylineRectPacker.Item<T>> sorted = Arrays.asList(items);
		long t0 = System.nanoTime();
		SkylineRectPacker.PackResult result = SkylineRectPacker.pack(sorted, this.maxWidth, this.maxHeight);
		if (result == null) {
			this.warpthread$packedResult = null;
			this.warpthread$packedItems = null;
			return;
		}
		long elapsedNanos = System.nanoTime() - t0;
		this.storageX = result.width();
		this.storageY = result.height();
		this.warpthread$packedItems = sorted;
		this.warpthread$packedResult = result;

		AtlasCacheService service = WarpThreadRuntime.atlasCacheService();
		if (service != null) {
			service.recordFastStitch(elapsedNanos, sorted.size());
		}
		double elapsedMs = elapsedNanos / 1_000_000.0;
		if (sorted.size() >= 1000 || elapsedMs >= 25.0) {
			WarpThread.LOGGER.info("[WarpThread] FastStitcher packed {} sprites into {}x{} in {} ms.",
				sorted.size(), result.width(), result.height(), String.format(Locale.ROOT, "%.1f", elapsedMs));
		}
		ci.cancel();
	}

	@Inject(method = "gatherSprites", at = @At("HEAD"), cancellable = true)
	private void warpthread$fastGatherSprites(Stitcher.SpriteLoader<T> loader, CallbackInfo ci) {
		SkylineRectPacker.PackResult result = this.warpthread$packedResult;
		List<SkylineRectPacker.Item<T>> packedItems = this.warpthread$packedItems;
		if (result == null || packedItems == null) {
			return;
		}
		int[] xs = result.x();
		int[] ys = result.y();
		for (int i = 0; i < packedItems.size(); i++) {
			//? if >=1.21.11 {
			loader.load(packedItems.get(i).entry(), xs[i], ys[i], this.padding);
			//?} else {
			/*loader.load(packedItems.get(i).entry(), xs[i], ys[i]);
			*///?}
		}
		ci.cancel();
	}
}
