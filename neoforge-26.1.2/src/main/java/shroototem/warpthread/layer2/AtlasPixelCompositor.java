package shroototem.warpthread.layer2;

import java.nio.ByteBuffer;

public final class AtlasPixelCompositor {
	private AtlasPixelCompositor() {
	}

	/**
	 * Copies an RGBA sprite (4 bytes/pixel) from {@code src} into {@code dst} at ({@code dstX}, {@code dstY})
	 * with clamped edge padding of width {@code padding}. Uses absolute ByteBuffer indices so disjoint sprite
	 * writes into the same destination buffer are safe to run in parallel across threads.
	 */
	public static void blitSpriteWithPadding(
		ByteBuffer src,
		int srcStridePixels,
		int spriteW,
		int spriteH,
		ByteBuffer dst,
		int dstStridePixels,
		int dstX,
		int dstY,
		int padding
	) {
		blitSubRectWithPadding(src, srcStridePixels, 0, 0, spriteW, spriteH, dst, dstStridePixels, dstX, dstY, padding);
	}

	/**
	 * Copies the RGBA sub-rectangle ({@code srcX}, {@code srcY}, {@code spriteW}, {@code spriteH}) from {@code src}
	 * into {@code dst} at ({@code dstX}, {@code dstY}) with clamped edge padding of width {@code padding}.
	 * Uses absolute ByteBuffer indices so disjoint sprite writes into the same destination buffer are safe to run
	 * in parallel across threads.
	 */
	public static void blitSubRectWithPadding(
		ByteBuffer src,
		int srcStridePixels,
		int srcX,
		int srcY,
		int spriteW,
		int spriteH,
		ByteBuffer dst,
		int dstStridePixels,
		int dstX,
		int dstY,
		int padding
	) {
		if (spriteW <= 0 || spriteH <= 0) {
			return;
		}
		int rowBytes = spriteW * 4;
		int srcStrideBytes = srcStridePixels * 4;
		int dstStrideBytes = dstStridePixels * 4;
		int srcXBytes = srcX * 4;
		int innerDstXBytes = (dstX + padding) * 4;

		for (int y = 0; y < spriteH; y++) {
			int srcRowOff = (srcY + y) * srcStrideBytes + srcXBytes;
			int dstRowBase = (dstY + padding + y) * dstStrideBytes;
			dst.put(dstRowBase + innerDstXBytes, src, srcRowOff, rowBytes);

			if (padding > 0) {
				int leftPixel = src.getInt(srcRowOff);
				int rightPixel = src.getInt(srcRowOff + (spriteW - 1) * 4);
				int leftBase = dstRowBase + dstX * 4;
				int rightBase = dstRowBase + (dstX + padding + spriteW) * 4;
				for (int p = 0; p < padding; p++) {
					int pOff = p * 4;
					dst.putInt(leftBase + pOff, leftPixel);
					dst.putInt(rightBase + pOff, rightPixel);
				}
			}
		}

		if (padding > 0) {
			int fullRowBytes = (spriteW + padding * 2) * 4;
			int padDstXBytes = dstX * 4;

			int topSrcOff = (dstY + padding) * dstStrideBytes + padDstXBytes;
			for (int p = 0; p < padding; p++) {
				int topDstOff = (dstY + p) * dstStrideBytes + padDstXBytes;
				dst.put(topDstOff, dst, topSrcOff, fullRowBytes);
			}

			int bottomSrcOff = (dstY + padding + spriteH - 1) * dstStrideBytes + padDstXBytes;
			for (int p = 0; p < padding; p++) {
				int bottomDstOff = (dstY + padding + spriteH + p) * dstStrideBytes + padDstXBytes;
				dst.put(bottomDstOff, dst, bottomSrcOff, fullRowBytes);
			}
		}
	}
}
