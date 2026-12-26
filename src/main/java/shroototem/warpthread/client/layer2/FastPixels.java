package shroototem.warpthread.client.layer2;

import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;

/**
 * Direct-memory pixel passes matching vanilla's {@code NativeImage.computeTransparency},
 * {@code TextureUtil.solidify}, and {@code MipmapGenerator.alphaTestCoverage}/{@code scaleAlphaToCoverage}
 * without per-pixel bounds checks, ABGR/ARGB conversions, or redundant passes.
 */
public final class FastPixels {
	private static final float[] SUBPIXEL_OFFSETS = {0.125f, 0.375f, 0.625f, 0.875f};

	private FastPixels() {
	}

	/**
	 * Scans an RGBA image sub-rectangle in native memory.
	 *
	 * @return bit 0 = hasTransparent (alpha == 0), bit 1 = hasTranslucent (0 < alpha < 255)
	 */
	public static int computeTransparencyFlags(long ptr, int stride, int x0, int y0, int x1, int y1) {
		boolean hasTransparent = false;
		boolean hasTranslucent = false;
		for (int y = y0; y < y1; y++) {
			long rowPtr = ptr + ((long) y * stride + x0) * 4L;
			for (int x = x0; x < x1; x++, rowPtr += 4L) {
				int alpha = MemoryUtil.memGetInt(rowPtr) >>> 24;
				if (alpha == 0) {
					hasTransparent = true;
					if (hasTranslucent) {
						return 3;
					}
				} else if (alpha != 255) {
					hasTranslucent = true;
					if (hasTransparent) {
						return 3;
					}
				}
			}
		}
		return (hasTransparent ? 1 : 0) | (hasTranslucent ? 2 : 0);
	}

	/**
	 * Bit-for-bit equivalent to {@code TextureUtil.solidify(NativeImage)} for RGBA images.
	 * Skips entirely when there are no transparent pixels or no opaque pixels, seeds only frontier
	 * opaque pixels in exact {@code (x, y)} order, and writes back only transparent pixels.
	 */
	public static void solidifyRgba(long ptr, int width, int height) {
		int total = width * height;
		if (total <= 0) {
			return;
		}
		int[] rgba = new int[total];
		int transparent = 0;
		for (int i = 0; i < total; i++) {
			int p = MemoryUtil.memGetInt(ptr + i * 4L);
			rgba[i] = p;
			if ((p >>> 24) == 0) {
				transparent++;
			}
		}
		if (transparent == 0) {
			return;
		}
		if (transparent == total) {
			for (int i = 0; i < total; i++) {
				if (rgba[i] != 0) {
					MemoryUtil.memPutInt(ptr + i * 4L, 0);
				}
			}
			return;
		}

		int[] dist = new int[total];
		Arrays.fill(dist, Integer.MAX_VALUE);
		int[] color = new int[total];
		int[] qx = new int[total];
		int[] qy = new int[total];
		int head = 0;
		int tail = 0;

		for (int x = 0; x < width; x++) {
			for (int y = 0; y < height; y++) {
				int idx = x + y * width;
				int p = rgba[idx];
				if ((p >>> 24) != 0) {
					dist[idx] = 0;
					color[idx] = p;
					if ((x + 1 < width && (rgba[idx + 1] >>> 24) == 0)
						|| (x > 0 && (rgba[idx - 1] >>> 24) == 0)
						|| (y + 1 < height && (rgba[idx + width] >>> 24) == 0)
						|| (y > 0 && (rgba[idx - width] >>> 24) == 0)) {
						qx[tail] = x;
						qy[tail] = y;
						tail++;
					}
				}
			}
		}

		while (head < tail) {
			int x = qx[head];
			int y = qy[head];
			head++;
			int idx = x + y * width;
			int nextDist = dist[idx] + 1;
			int c = color[idx];

			if (x + 1 < width && dist[idx + 1] > nextDist) {
				dist[idx + 1] = nextDist;
				color[idx + 1] = c;
				qx[tail] = x + 1;
				qy[tail] = y;
				tail++;
			}
			if (x > 0 && dist[idx - 1] > nextDist) {
				dist[idx - 1] = nextDist;
				color[idx - 1] = c;
				qx[tail] = x - 1;
				qy[tail] = y;
				tail++;
			}
			if (y + 1 < height && dist[idx + width] > nextDist) {
				dist[idx + width] = nextDist;
				color[idx + width] = c;
				qx[tail] = x;
				qy[tail] = y + 1;
				tail++;
			}
			if (y > 0 && dist[idx - width] > nextDist) {
				dist[idx - width] = nextDist;
				color[idx - width] = c;
				qx[tail] = x;
				qy[tail] = y - 1;
				tail++;
			}
		}

		for (int i = 0; i < total; i++) {
			if ((rgba[i] >>> 24) == 0) {
				MemoryUtil.memPutInt(ptr + i * 4L, color[i] & 0x00FFFFFF);
			}
		}
	}

	public static float alphaTestCoverage(long ptr, int width, int height, float alphaCutoff, float alphaScale) {
		int total = width * height;
		float[] alphas = new float[total];
		for (int i = 0; i < total; i++) {
			alphas[i] = (MemoryUtil.memGetInt(ptr + i * 4L) >>> 24) / 255.0f;
		}
		return alphaTestCoverage(alphas, width, height, alphaCutoff, alphaScale);
	}

	public static float alphaTestCoverage(float[] alphas, int width, int height, float alphaCutoff, float alphaScale) {
		float totalCoverage = 0.0f;
		int maxY = height - 1;
		int maxX = width - 1;
		for (int y = 0; y < maxY; y++) {
			int row0 = y * width;
			int row1 = row0 + width;
			for (int x = 0; x < maxX; x++) {
				float a00 = clamp01(alphas[row0 + x] * alphaScale);
				float a10 = clamp01(alphas[row0 + x + 1] * alphaScale);
				float a01 = clamp01(alphas[row1 + x] * alphaScale);
				float a11 = clamp01(alphas[row1 + x + 1] * alphaScale);

				if (a00 <= alphaCutoff && a10 <= alphaCutoff && a01 <= alphaCutoff && a11 <= alphaCutoff) {
					continue;
				}
				if (a00 > alphaCutoff && a10 > alphaCutoff && a01 > alphaCutoff && a11 > alphaCutoff) {
					totalCoverage += 1.0f;
					continue;
				}

				float passed = 0.0f;
				for (int sy = 0; sy < 4; sy++) {
					float fy = SUBPIXEL_OFFSETS[sy];
					float invFy = 1.0f - fy;
					for (int sx = 0; sx < 4; sx++) {
						float fx = SUBPIXEL_OFFSETS[sx];
						float invFx = 1.0f - fx;
						float val = a00 * invFx * invFy + a10 * fx * invFy + a01 * invFx * fy + a11 * fx * fy;
						if (val > alphaCutoff) {
							passed += 1.0f;
						}
					}
				}
				totalCoverage += passed / 16.0f;
			}
		}
		return totalCoverage / (float) (maxX * maxY);
	}

	public static void scaleAlphaToCoverage(long ptr, int width, int height, float desiredCoverage, float alphaCutoff, float alphaCutoffBias) {
		int total = width * height;
		int[] raw = new int[total];
		float[] alphas = new float[total];
		for (int i = 0; i < total; i++) {
			int p = MemoryUtil.memGetInt(ptr + i * 4L);
			raw[i] = p;
			alphas[i] = (p >>> 24) / 255.0f;
		}

		float minScale = 0.0f;
		float maxScale = 4.0f;
		float scale = 1.0f;
		float bestScale = 1.0f;
		float bestDiff = Float.MAX_VALUE;
		for (int iter = 0; iter < 5; iter++) {
			float coverage = alphaTestCoverage(alphas, width, height, alphaCutoff, scale);
			float diff = Math.abs(coverage - desiredCoverage);
			if (diff < bestDiff) {
				bestDiff = diff;
				bestScale = scale;
			}
			if (coverage < desiredCoverage) {
				minScale = scale;
			} else if (coverage > desiredCoverage) {
				maxScale = scale;
			} else {
				break;
			}
			scale = (minScale + maxScale) * 0.5f;
		}

		for (int i = 0; i < total; i++) {
			float a = clamp01(alphas[i] * bestScale + alphaCutoffBias + 0.025f);
			int aByte = (int) Math.floor(a * 255.0f);
			MemoryUtil.memPutInt(ptr + i * 4L, (aByte << 24) | (raw[i] & 0x00FFFFFF));
		}
	}

	private static float clamp01(float v) {
		return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
	}
}
