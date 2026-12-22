package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Transparency;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationFrame;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.system.MemoryUtil;
import shroototem.warpthread.WarpThread;
import shroototem.warpthread.client.mixin.AnimatedTextureAccessor;
import shroototem.warpthread.client.mixin.FrameInfoAccessor;
import shroototem.warpthread.client.mixin.TextureAtlasSpriteAccessor;
import shroototem.warpthread.layer2.AtlasCacheData;

public final class ClientAtlasCacheBridge {
	private static final Field ANIMATED_TEXTURE_FIELD = resolveAnimatedTextureField();
	private static final ThreadLocal<Transparency> CACHED_TRANSPARENCY = new ThreadLocal<>();

	private ClientAtlasCacheBridge() {
	}

	public static Transparency getCachedTransparencyOverride() {
		return CACHED_TRANSPARENCY.get();
	}

	static void setCachedTransparencyOverride(Transparency transparency) {
		CACHED_TRANSPARENCY.set(transparency);
	}

	static void clearCachedTransparencyOverride() {
		CACHED_TRANSPARENCY.remove();
	}

	private static Field resolveAnimatedTextureField() {
		try {
			Field field = SpriteContents.class.getDeclaredField("animatedTexture");
			field.setAccessible(true);
			return field;
		} catch (Throwable t) {
			WarpThread.LOGGER.warn("[WarpThread] Failed to resolve SpriteContents.animatedTexture: {}", t.toString());
			return null;
		}
	}

	public static long computePackListHash(ResourceManager resourceManager) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			List<PackResources> packs = resourceManager.listPacks().toList();
			for (PackResources pack : packs) {
				byte[] idBytes = pack.packId().getBytes(StandardCharsets.UTF_8);
				md.update(idBytes);
				md.update((byte) 0);
			}
			try {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null && mc.options != null) {
					int filtering = mc.options.textureFiltering().get().ordinal();
					int anisotropy = mc.options.maxAnisotropyBit().get();
					ByteBuffer optBuf = ByteBuffer.allocate(8);
					optBuf.putInt(filtering);
					optBuf.putInt(anisotropy);
					md.update(optBuf.array());
				}
			} catch (Throwable _) {
				// Ignore in headless/test contexts where Minecraft options are unavailable.
			}
			return ByteBuffer.wrap(md.digest()).getLong();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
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
			if (!bridge.warpthread$getAdditionalMetadata().isEmpty()) {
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
				if (img == null || img.isClosed() || img.format() != NativeImage.Format.RGBA) {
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
				transparency.hasTransparent(),
				transparency.hasTranslucent(),
				bridge.warpthread$getMipmapStrategy().ordinal(),
				bridge.warpthread$getAlphaCutoffBias(),
				animData,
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
			cached.sprites().parallelStream().forEach(spriteData -> {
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
					CACHED_TRANSPARENCY.set(Transparency.of(spriteData.hasTransparent(), spriteData.hasTranslucent()));
					SpriteContents contents;
					try {
						contents = new SpriteContents(
							spriteId,
							new FrameSize(spriteData.frameWidth(), spriteData.frameHeight()),
							mipImages[0],
							animOpt,
							List.of(),
							texMeta
						);
					} finally {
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
						if (mipImages[i] != null && !mipImages[i].isClosed()) {
							mipImages[i].close();
						}
					}
					throw t;
				}
			});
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
		} catch (Throwable _) {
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
		} catch (Throwable _) {
			return null;
		}
	}

	private static void closeAllSprites(Map<Identifier, TextureAtlasSprite> regions) {
		for (TextureAtlasSprite sprite : regions.values()) {
			try {
				sprite.close();
			} catch (Throwable _) {
				// Best-effort cleanup of native STB buffers.
			}
		}
	}
}
