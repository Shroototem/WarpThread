package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
//? if >=26.1
import com.mojang.blaze3d.platform.Transparency;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationFrame;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.gui.GuiMetadataSection;
import net.minecraft.client.resources.metadata.gui.GuiSpriteScaling;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import org.lwjgl.system.MemoryUtil;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.client.mixin.AnimatedTextureAccessor;
import shroototem.warpthread.client.mixin.FrameInfoAccessor;
import shroototem.warpthread.client.mixin.TextureAtlasSpriteAccessor;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer2.AtlasCacheData;

public final class ClientAtlasCacheBridge {
	private static final Field ANIMATED_TEXTURE_FIELD = resolveAnimatedTextureField();
	//? if >=26.1
	private static final ThreadLocal<Transparency> CACHED_TRANSPARENCY = new ThreadLocal<>();

	private ClientAtlasCacheBridge() {
	}

	//? if >=26.1 {
	public static Transparency getCachedTransparencyOverride() {
		return CACHED_TRANSPARENCY.get();
	}

	static void setCachedTransparencyOverride(Transparency transparency) {
		CACHED_TRANSPARENCY.set(transparency);
	}

	static void clearCachedTransparencyOverride() {
		CACHED_TRANSPARENCY.remove();
	}
	//?}

	private static Field resolveAnimatedTextureField() {
		try {
			// By its type, because its name depends on the mod loader.
			for (Field field : SpriteContents.class.getDeclaredFields()) {
				if (AnimatedTextureAccessor.class.isAssignableFrom(field.getType())) {
					field.setAccessible(true);
					return field;
				}
			}
			return null;
		} catch (Throwable t) {
			WarpThread.LOGGER.warn("[WarpThread] Failed to find the animations of sprites: {}", t.toString());
			return null;
		}
	}

	public static AtlasCacheData.CachedAtlasData snapshotPreparations(
		SpriteLoader.Preparations prep,
		Identifier atlasLocation,
		int requestedMipLevel,
		int maxTextureSize,
		long packListHash
	) {
		if (prep == null || prep.regions() == null || prep.regions().isEmpty() || ANIMATED_TEXTURE_FIELD == null) {
			return null;
		}
		// Fast zero-allocation pre-validation pass before copying any pixel buffers.
		int expectedMips = prep.mipLevel() + 1;
		for (Map.Entry<Identifier, TextureAtlasSprite> entry : prep.regions().entrySet()) {
			TextureAtlasSprite sprite = entry.getValue();
			if (sprite.getClass() != TextureAtlasSprite.class) {
				WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} has custom class {}).",
					atlasLocation, entry.getKey(), sprite.getClass().getName());
				return null;
			}
			SpriteContents contents = sprite.contents();
			if (contents.getClass() != SpriteContents.class) {
				WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} has custom contents class {}).",
					atlasLocation, entry.getKey(), contents.getClass().getName());
				return null;
			}
			if (!(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
				WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} missing WarpThread bridge).",
					atlasLocation, entry.getKey());
				return null;
			}
			if (!isSupportedAdditionalMetadata(bridge.warpthread$getAdditionalMetadata())) {
				WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} has additionalMetadata).",
					atlasLocation, entry.getKey());
				return null;
			}
			NativeImage[] mips = bridge.warpthread$getByMipLevel();
			if (mips == null || mips.length != expectedMips) {
				WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} mipCount={} != expected {}).",
					atlasLocation, entry.getKey(), mips == null ? "null" : mips.length, expectedMips);
				return null;
			}
			for (int level = 0; level < mips.length; level++) {
				NativeImage img = mips[level];
				if (img == null || img.getPointer() == 0L || img.format() != NativeImage.Format.RGBA) {
					WarpThread.LOGGER.info("[WarpThread] Skipping atlas cache for {} (sprite {} level {} invalid/closed/non-RGBA).",
						atlasLocation, entry.getKey(), level);
					return null;
				}
			}
		}

		List<AtlasCacheData.CachedSpriteData> cachedSprites = new ArrayList<>(prep.regions().size());
		for (Map.Entry<Identifier, TextureAtlasSprite> entry : prep.regions().entrySet()) {
			TextureAtlasSprite sprite = entry.getValue();
			SpriteContents contents = sprite.contents();
			WarpThreadSpriteContentsBridge bridge = (WarpThreadSpriteContentsBridge) contents;
			NativeImage[] mips = bridge.warpthread$getByMipLevel();

			byte[][] mipBytes = new byte[mips.length][];
			for (int level = 0; level < mips.length; level++) {
				NativeImage img = mips[level];
				ByteBuffer src = MemoryUtil.memByteBuffer(img.getPointer(), img.getWidth() * img.getHeight() * 4);
				byte[] copy = new byte[src.remaining()];
				src.get(copy);
				mipBytes[level] = copy;
			}

			AtlasCacheData.CachedAnimationData animData = extractAnimation(contents);
			AtlasCacheData.CachedGuiScaling guiScaling = extractGuiScaling(bridge.warpthread$getAdditionalMetadata());
			//? if >=26.1
			Transparency transparency = contents.transparency();
			int padding = ((TextureAtlasSpriteAccessor) sprite).warpthread$getPadding();
			cachedSprites.add(new AtlasCacheData.CachedSpriteData(
				entry.getKey().toString(),
				sprite.getX(),
				sprite.getY(),
				padding,
				contents.width(),
				contents.height(),
				mips[0].getWidth(),
				mips[0].getHeight(),
				//? if >=26.1 {
				transparency.hasTransparent(),
				transparency.hasTranslucent(),
				//?} else {
				/*false,
				false,
				*///?}
				bridge.warpthread$getMipmapStrategy().ordinal(),
				bridge.warpthread$getAlphaCutoffBias(),
				animData,
				guiScaling,
				mipBytes
			));
		}

		return new AtlasCacheData.CachedAtlasData(
			atlasLocation.toString(),
			prep.width(),
			prep.height(),
			prep.mipLevel(),
			requestedMipLevel,
			maxTextureSize,
			packListHash,
			cachedSprites
		);
	}

	public static SpriteLoader.Preparations loadCachedPreparations(
		AtlasCacheData.CachedAtlasData cached,
		Identifier atlasLocation
	) throws IOException {
		ConcurrentHashMap<Identifier, TextureAtlasSprite> regions = new ConcurrentHashMap<>(cached.sprites().size() * 2);
		MipmapStrategy[] strategies = MipmapStrategy.values();

		try {
			cached.sprites().parallelStream().forEach(GameLoader.each(spriteData -> {
				Identifier spriteId = Identifier.parse(spriteData.spriteId());
				byte[][] mipRgba = spriteData.mipLevelRgba();
				int mipCount = mipRgba.length;
				NativeImage[] mipImages = new NativeImage[mipCount];
				int allocated = 0;
				try {
					for (int level = 0; level < mipCount; level++) {
						int w = Math.max(1, spriteData.origWidth() >> level);
						int h = Math.max(1, spriteData.origHeight() >> level);
						NativeImage img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
						mipImages[level] = img;
						allocated++;
						ByteBuffer dst = MemoryUtil.memByteBuffer(img.getPointer(), w * h * 4);
						if (dst.capacity() != mipRgba[level].length) {
							throw new IllegalStateException("Mip pixel buffer size mismatch for " + spriteId + " level " + level);
						}
						dst.clear();
						dst.put(mipRgba[level]);
					}

					Optional<AnimationMetadataSection> animOpt = Optional.empty();
					AtlasCacheData.CachedAnimationData anim = spriteData.animation();
					if (anim != null) {
						List<AnimationFrame> frames = new ArrayList<>(anim.frameIndices().length);
						for (int i = 0; i < anim.frameIndices().length; i++) {
							frames.add(new AnimationFrame(anim.frameIndices()[i], Optional.of(anim.frameTimes()[i])));
						}
						animOpt = Optional.of(new AnimationMetadataSection(
							frames.isEmpty() ? Optional.empty() : Optional.of(frames),
							Optional.of(spriteData.frameWidth()),
							Optional.of(spriteData.frameHeight()),
							1,
							anim.interpolateFrames()
						));
					}

					int stratOrd = spriteData.mipmapStrategyOrdinal();
					MipmapStrategy strategy = (stratOrd >= 0 && stratOrd < strategies.length)
						? strategies[stratOrd]
						: MipmapStrategy.AUTO;
					Optional<TextureMetadataSection> texMeta = Optional.of(
						new TextureMetadataSection(false, false, strategy, spriteData.alphaCutoffBias())
					);

					// mipImages[0] is passed as originalImage so SpriteContents.close() frees each NativeImage exactly once.
					//? if >=26.1
					CACHED_TRANSPARENCY.set(Transparency.of(spriteData.hasTransparent(), spriteData.hasTranslucent()));
					List<MetadataSectionType.WithValue<?>> extraMeta = buildAdditionalMetadata(spriteData.guiScaling());
					SpriteContents contents;
					try {
						contents = new SpriteContents(
							spriteId,
							new FrameSize(spriteData.frameWidth(), spriteData.frameHeight()),
							mipImages[0],
							animOpt,
							extraMeta,
							texMeta
						);
					} finally {
						//? if >=26.1
						CACHED_TRANSPARENCY.remove();
					}
					((WarpThreadSpriteContentsBridge) contents).warpthread$setByMipLevel(mipImages);
					TextureAtlasSprite sprite = TextureAtlasSpriteAccessor.warpthread$create(
						atlasLocation,
						contents,
						cached.atlasWidth(),
						cached.atlasHeight(),
						spriteData.x(),
						spriteData.y(),
						spriteData.padding()
					);
					regions.put(spriteId, sprite);
				} catch (Throwable t) {
					for (int i = 0; i < allocated; i++) {
						if (mipImages[i] != null && mipImages[i].getPointer() != 0L) {
							mipImages[i].close();
						}
					}
					throw t;
				}
			}));
		} catch (RuntimeException e) {
			closeAllSprites(regions);
			throw new IOException("Failed to reconstruct cached atlas " + atlasLocation + ": " + e.getMessage(), e);
		}

		TextureAtlasSprite missingSprite = regions.get(MissingTextureAtlasSprite.getLocation());
		if (missingSprite == null) {
			closeAllSprites(regions);
			throw new IOException("Cached atlas " + atlasLocation + " missing fallback sprite");
		}
		return new SpriteLoader.Preparations(
			cached.atlasWidth(),
			cached.atlasHeight(),
			cached.finalMipLevel(),
			missingSprite,
			regions,
			CompletableFuture.completedFuture(null)
		);
	}

	static Object getAnimatedTexture(SpriteContents contents) {
		if (contents == null || ANIMATED_TEXTURE_FIELD == null) {
			return null;
		}
		try {
			return ANIMATED_TEXTURE_FIELD.get(contents);
		} catch (Throwable ignored) {
			return null;
		}
	}

	static AtlasCacheData.CachedAnimationData extractAnimation(SpriteContents contents) {
		try {
			Object animObj = ANIMATED_TEXTURE_FIELD.get(contents);
			if (animObj == null) {
				return null;
			}
			AnimatedTextureAccessor anim = (AnimatedTextureAccessor) animObj;
			List<?> frames = anim.warpthread$getFrames();
			int count = frames.size();
			int[] indices = new int[count];
			int[] times = new int[count];
			for (int i = 0; i < count; i++) {
				FrameInfoAccessor frame = (FrameInfoAccessor) frames.get(i);
				indices[i] = frame.warpthread$getIndex();
				times[i] = frame.warpthread$getTime();
			}
			return new AtlasCacheData.CachedAnimationData(
				anim.warpthread$getFrameRowSize(),
				anim.warpthread$isInterpolateFrames(),
				indices,
				times
			);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static boolean isSupportedAdditionalMetadata(List<MetadataSectionType.WithValue<?>> metadata) {
		if (metadata.isEmpty()) {
			return true;
		}
		if (metadata.size() != 1) {
			return false;
		}
		MetadataSectionType.WithValue<?> entry = metadata.get(0);
		if (entry == null || entry.type() != GuiMetadataSection.TYPE || !(entry.value() instanceof GuiMetadataSection gui)) {
			return false;
		}
		GuiSpriteScaling scaling = gui.scaling();
		return scaling instanceof GuiSpriteScaling.Stretch
			|| scaling instanceof GuiSpriteScaling.Tile
			|| scaling instanceof GuiSpriteScaling.NineSlice;
	}

	private static AtlasCacheData.CachedGuiScaling extractGuiScaling(List<MetadataSectionType.WithValue<?>> metadata) {
		if (metadata.isEmpty()) {
			return null;
		}
		GuiMetadataSection gui = (GuiMetadataSection) metadata.get(0).value();
		GuiSpriteScaling scaling = gui.scaling();
		if (scaling instanceof GuiSpriteScaling.Stretch) {
			return AtlasCacheData.CachedGuiScaling.stretch();
		}
		if (scaling instanceof GuiSpriteScaling.Tile tile) {
			return AtlasCacheData.CachedGuiScaling.tile(tile.width(), tile.height());
		}
		if (scaling instanceof GuiSpriteScaling.NineSlice slice) {
			GuiSpriteScaling.NineSlice.Border border = slice.border();
			return AtlasCacheData.CachedGuiScaling.nineSlice(
				slice.width(), slice.height(),
				border.left(), border.top(), border.right(), border.bottom(),
				slice.stretchInner()
			);
		}
		return null;
	}

	private static List<MetadataSectionType.WithValue<?>> buildAdditionalMetadata(AtlasCacheData.CachedGuiScaling cached) {
		if (cached == null) {
			return List.of();
		}
		GuiSpriteScaling scaling;
		if (cached.kind() == AtlasCacheData.GUI_SCALING_STRETCH) {
			scaling = GuiSpriteScaling.DEFAULT;
		} else if (cached.kind() == AtlasCacheData.GUI_SCALING_TILE) {
			scaling = new GuiSpriteScaling.Tile(cached.width(), cached.height());
		} else {
			scaling = new GuiSpriteScaling.NineSlice(
				cached.width(),
				cached.height(),
				new GuiSpriteScaling.NineSlice.Border(cached.left(), cached.top(), cached.right(), cached.bottom()),
				cached.stretchInner()
			);
		}
		return List.of(GuiMetadataSection.TYPE.withValue(new GuiMetadataSection(scaling)));
	}

	private static void closeAllSprites(Map<Identifier, TextureAtlasSprite> regions) {
		for (TextureAtlasSprite sprite : regions.values()) {
			try {
				sprite.close();
			} catch (Throwable ignored) {
				// Best-effort cleanup of native STB buffers.
			}
		}
	}
}
