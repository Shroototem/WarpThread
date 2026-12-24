package shroototem.warpthread.layer2;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

final class AtlasPixelCompositorTest {
	@Test
	void blitWithoutPaddingCopiesExactPixelsWithStride() {
		// 4x2 source image, copy top-left 2x2 sprite into 8x4 destination at (3, 1).
		ByteBuffer src = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder());
		setPixel(src, 4, 0, 0, 0x11223344);
		setPixel(src, 4, 1, 0, 0x22334455);
		setPixel(src, 4, 0, 1, 0x33445566);
		setPixel(src, 4, 1, 1, 0x44556677);

		ByteBuffer dst = ByteBuffer.allocateDirect(8 * 4 * 4).order(ByteOrder.nativeOrder());
		AtlasPixelCompositor.blitSpriteWithPadding(src, 4, 2, 2, dst, 8, 3, 1, 0);

		assertEquals(0x11223344, getPixel(dst, 8, 3, 1));
		assertEquals(0x22334455, getPixel(dst, 8, 4, 1));
		assertEquals(0x33445566, getPixel(dst, 8, 3, 2));
		assertEquals(0x44556677, getPixel(dst, 8, 4, 2));
		// Neighboring pixels stay untouched (0).
		assertEquals(0, getPixel(dst, 8, 2, 1));
		assertEquals(0, getPixel(dst, 8, 5, 2));
	}

	@Test
	void blitWithPaddingClampsEdgesAndCorners() {
		for (int padding : new int[]{1, 2}) {
			int sw = 2;
			int sh = 2;
			ByteBuffer src = ByteBuffer.allocateDirect(sw * sh * 4).order(ByteOrder.nativeOrder());
			int tl = 0xAA010203;
			int tr = 0xBB040506;
			int bl = 0xCC070809;
			int br = 0xDD0A0B0C;
			setPixel(src, sw, 0, 0, tl);
			setPixel(src, sw, 1, 0, tr);
			setPixel(src, sw, 0, 1, bl);
			setPixel(src, sw, 1, 1, br);

			int dw = sw + padding * 2 + 4;
			int dh = sh + padding * 2 + 4;
			int dstX = 2;
			int dstY = 2;
			ByteBuffer dst = ByteBuffer.allocateDirect(dw * dh * 4).order(ByteOrder.nativeOrder());

			AtlasPixelCompositor.blitSpriteWithPadding(src, sw, sw, sh, dst, dw, dstX, dstY, padding);

			for (int y = 0; y < sh + padding * 2; y++) {
				for (int x = 0; x < sw + padding * 2; x++) {
					int expected;
					int clampedX = Math.max(0, Math.min(sw - 1, x - padding));
					int clampedY = Math.max(0, Math.min(sh - 1, y - padding));
					if (clampedY == 0 && clampedX == 0) {
						expected = tl;
					} else if (clampedY == 0 && clampedX == 1) {
						expected = tr;
					} else if (clampedY == 1 && clampedX == 0) {
						expected = bl;
					} else {
						expected = br;
					}
					assertEquals(expected, getPixel(dst, dw, dstX + x, dstY + y),
						"pad=" + padding + " mismatch at (" + x + "," + y + ")");
				}
			}
			// Outside padded rect remains zero.
			assertEquals(0, getPixel(dst, dw, dstX - 1, dstY));
			assertEquals(0, getPixel(dst, dw, dstX + sw + padding * 2, dstY));
		}
	}

	@Test
	void blitSubRectWithoutPaddingCopiesSelectedFrame() {
		// 6x4 source sheet with 2x2 frames; pick frame at (srcX=2, srcY=2).
		ByteBuffer src = ByteBuffer.allocateDirect(6 * 4 * 4).order(ByteOrder.nativeOrder());
		setPixel(src, 6, 2, 2, 0x10203040);
		setPixel(src, 6, 3, 2, 0x20304050);
		setPixel(src, 6, 2, 3, 0x30405060);
		setPixel(src, 6, 3, 3, 0x40506070);
		// Noise outside selected sub-rect.
		setPixel(src, 6, 0, 0, 0xDEADBEEF);
		setPixel(src, 6, 4, 2, 0xCAFEBABE);

		ByteBuffer dst = ByteBuffer.allocateDirect(8 * 6 * 4).order(ByteOrder.nativeOrder());
		AtlasPixelCompositor.blitSubRectWithPadding(src, 6, 2, 2, 2, 2, dst, 8, 3, 1, 0);

		assertEquals(0x10203040, getPixel(dst, 8, 3, 1));
		assertEquals(0x20304050, getPixel(dst, 8, 4, 1));
		assertEquals(0x30405060, getPixel(dst, 8, 3, 2));
		assertEquals(0x40506070, getPixel(dst, 8, 4, 2));
		assertEquals(0, getPixel(dst, 8, 2, 1));
		assertEquals(0, getPixel(dst, 8, 5, 2));
	}

	@Test
	void blitSubRectWithPaddingClampsSelectedFrameEdges() {
		int padding = 2;
		ByteBuffer src = ByteBuffer.allocateDirect(6 * 6 * 4).order(ByteOrder.nativeOrder());
		int tl = 0xAA112233;
		int tr = 0xBB445566;
		int bl = 0xCC778899;
		int br = 0xDDAABBCC;
		setPixel(src, 6, 2, 3, tl);
		setPixel(src, 6, 3, 3, tr);
		setPixel(src, 6, 2, 4, bl);
		setPixel(src, 6, 3, 4, br);
		setPixel(src, 6, 1, 3, 0xFFFFFFFF);
		setPixel(src, 6, 4, 4, 0xFFFFFFFF);

		int dw = 2 + padding * 2 + 4;
		int dh = 2 + padding * 2 + 4;
		ByteBuffer dst = ByteBuffer.allocateDirect(dw * dh * 4).order(ByteOrder.nativeOrder());
		AtlasPixelCompositor.blitSubRectWithPadding(src, 6, 2, 3, 2, 2, dst, dw, 1, 1, padding);

		for (int y = 0; y < 2 + padding * 2; y++) {
			for (int x = 0; x < 2 + padding * 2; x++) {
				int cx = Math.max(0, Math.min(1, x - padding));
				int cy = Math.max(0, Math.min(1, y - padding));
				int expected = (cy == 0) ? (cx == 0 ? tl : tr) : (cx == 0 ? bl : br);
				assertEquals(expected, getPixel(dst, dw, 1 + x, 1 + y),
					"sub-rect pad mismatch at (" + x + "," + y + ")");
			}
		}
		assertEquals(0, getPixel(dst, dw, 0, 1));
		assertEquals(0, getPixel(dst, dw, 1 + 2 + padding * 2, 1));
	}

	@Test
	void parallelDisjointBlitsProduceExactComposite() {
		int cols = 16;
		int rows = 16;
		int sw = 16;
		int sh = 16;
		int pad = 2;
		int cell = sw + pad * 2;
		int dw = cols * cell;
		int dh = rows * cell;
		ByteBuffer dst = ByteBuffer.allocateDirect(dw * dh * 4).order(ByteOrder.nativeOrder());

		IntStream.range(0, cols * rows).parallel().forEach(i -> {
			int color = 0xFF000000 | (i * 0x010101 & 0x00FFFFFF);
			ByteBuffer src = ByteBuffer.allocateDirect(sw * sh * 4).order(ByteOrder.nativeOrder());
			for (int p = 0; p < sw * sh; p++) {
				src.putInt(p * 4, color);
			}
			int dx = (i % cols) * cell;
			int dy = (i / cols) * cell;
			AtlasPixelCompositor.blitSpriteWithPadding(src, sw, sw, sh, dst, dw, dx, dy, pad);
		});

		for (int i = 0; i < cols * rows; i++) {
			int color = 0xFF000000 | (i * 0x010101 & 0x00FFFFFF);
			int dx = (i % cols) * cell;
			int dy = (i / cols) * cell;
			assertEquals(color, getPixel(dst, dw, dx, dy));
			assertEquals(color, getPixel(dst, dw, dx + cell - 1, dy + cell - 1));
			assertEquals(color, getPixel(dst, dw, dx + pad + 7, dy + pad + 8));
		}
	}

	private static void setPixel(ByteBuffer buf, int stride, int x, int y, int value) {
		buf.putInt((y * stride + x) * 4, value);
	}

	private static int getPixel(ByteBuffer buf, int stride, int x, int y) {
		return buf.getInt((y * stride + x) * 4);
	}
}
