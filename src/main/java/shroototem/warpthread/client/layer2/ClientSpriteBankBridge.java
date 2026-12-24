package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.platform.NativeImage;
//? if >=26.1
import com.mojang.blaze3d.platform.Transparency;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.texture.MipmapStrategy;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationFrame;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;
import shroototem.warpthread.layer0.GameLoader;
import shroototem.warpthread.layer2.AtlasCacheData;
import shroototem.warpthread.layer2.SpriteBankCache;

public final class ClientSpriteBankBridge {
	private static final int MIN_BANK_SPRITES = 256;
	private static final MipmapStrategy[] MIPMAP_STRATEGIES = MipmapStrategy.values();

	private ClientSpriteBankBridge() {
	}

	public static SpriteContents tryLoadSprite(SpriteBankCache.Reader reader, Identifier spriteId) {
		if (reader == null || spriteId == null) {
			return null;
		}
		return tryLoadSprite(reader.readSprite(spriteId.toString()), spriteId);
	}

	public static SpriteContents tryLoadSprite(SpriteBankCache.CachedBankSprite cached, Identifier spriteId) {
		if (cached == null || spriteId == null) {
			return null;
		}
		NativeImage img = null;
		try {
			int w = cached.origWidth();
			int h = cached.origHeight();
			byte[] rgba = cached.mip0Rgba();
			if (w <= 0 || h <= 0 || rgba.length != w * h * 4) {
				return null;
			}
			img = new NativeImage(NativeImage.Format.RGBA, w, h, false);
			ByteBuffer dst = MemoryUtil.memByteBuffer(img.getPointer(), w * h * 4);
			dst.clear();
			dst.put(rgba);

			Optional<AnimationMetadataSection> animOpt = Optional.empty();
			AtlasCacheData.CachedAnimationData anim = cached.animation();
			if (anim != null) {
				List<AnimationFrame> frames = new ArrayList<>(anim.frameIndices().length);
				for (int i = 0; i < anim.frameIndices().length; i++) {
					frames.add(new AnimationFrame(anim.frameIndices()[i], Optional.of(anim.frameTimes()[i])));
				}
				animOpt = Optional.of(new AnimationMetadataSection(
					frames.isEmpty() ? Optional.empty() : Optional.of(frames),
					Optional.of(cached.frameWidth()),
					Optional.of(cached.frameHeight()),
					1,
					anim.interpolateFrames()
				));
			}

			int stratOrd = cached.mipStrategyOrdinal();
			MipmapStrategy strategy = (stratOrd >= 0 && stratOrd < MIPMAP_STRATEGIES.length)
				? MIPMAP_STRATEGIES[stratOrd]
				: MipmapStrategy.AUTO;
			Optional<TextureMetadataSection> texMeta = Optional.of(
				new TextureMetadataSection(false, false, strategy, cached.alphaCutoffBias())
			);

			//? if >=26.1 {
			ClientAtlasCacheBridge.setCachedTransparencyOverride(
				Transparency.of(cached.hasTransparent(), cached.hasTranslucent())
			);
			//?}
			SpriteContents contents;
			try {
				contents = new SpriteContents(
					spriteId,
					new FrameSize(cached.frameWidth(), cached.frameHeight()),
					img,
					animOpt,
					List.of(),
					texMeta
				);
			} finally {
				//? if >=26.1
				ClientAtlasCacheBridge.clearCachedTransparencyOverride();
			}
			// SpriteBankCache snapshots mip0 after readyForUpload()/solidify() already ran on Launch #1.
			((WarpThreadSpriteContentsBridge) contents).warpthread$setAlreadySolidified(true);
			return contents;
		} catch (Throwable ignored) {
			if (img != null && img.getPointer() != 0L) {
				img.close();
			}
			return null;
		}
	}

	public static SpriteBankCache.BankData snapshotStandardSprites(
		SpriteLoader.Preparations prep,
		Identifier atlasLocation,
		long packListHash
	) {
		if (prep == null || prep.regions() == null || prep.regions().size() < MIN_BANK_SPRITES) {
			return null;
		}
		record EligibleEntry(Identifier id, SpriteContents contents, WarpThreadSpriteContentsBridge bridge, NativeImage mip0) {
		}
		List<EligibleEntry> eligible = new ArrayList<>(prep.regions().size());
		for (Map.Entry<Identifier, TextureAtlasSprite> entry : prep.regions().entrySet()) {
			TextureAtlasSprite sprite = entry.getValue();
			if (sprite.getClass() != TextureAtlasSprite.class) {
				continue;
			}
			SpriteContents contents = sprite.contents();
			if (contents.getClass() != SpriteContents.class || !(contents instanceof WarpThreadSpriteContentsBridge bridge)) {
				continue;
			}
			if (!bridge.warpthread$getAdditionalMetadata().isEmpty()) {
				continue;
			}
			NativeImage[] mips = bridge.warpthread$getByMipLevel();
			if (mips == null || mips.length == 0) {
				continue;
			}
			NativeImage mip0 = mips[0];
			if (mip0 == null || mip0.getPointer() == 0L || mip0.format() != NativeImage.Format.RGBA) {
				continue;
			}
			eligible.add(new EligibleEntry(entry.getKey(), contents, bridge, mip0));
		}
		if (eligible.size() < MIN_BANK_SPRITES) {
			return null;
		}

		var stream = eligible.size() >= 256 ? eligible.parallelStream() : eligible.stream();
		List<SpriteBankCache.CachedBankSprite> sprites = stream.map(GameLoader.map(e -> {
			NativeImage mip0 = e.mip0();
			int w = mip0.getWidth();
			int h = mip0.getHeight();
			ByteBuffer src = MemoryUtil.memByteBuffer(mip0.getPointer(), w * h * 4);
			byte[] copy = new byte[w * h * 4];
			src.get(0, copy);
			AtlasCacheData.CachedAnimationData anim = ClientAtlasCacheBridge.extractAnimation(e.contents());
			//? if >=26.1
			Transparency tr = e.contents().transparency();
			return new SpriteBankCache.CachedBankSprite(
				e.id().toString(),
				e.contents().width(),
				e.contents().height(),
				w,
				h,
				//? if >=26.1 {
				tr.hasTransparent(),
				tr.hasTranslucent(),
				//?} else {
				/*false,
				false,
				*///?}
				e.bridge().warpthread$getMipmapStrategy().ordinal(),
				e.bridge().warpthread$getAlphaCutoffBias(),
				anim,
				copy
			);
		})).toList();

		return new SpriteBankCache.BankData(atlasLocation.toString(), packListHash, sprites);
	}
}
