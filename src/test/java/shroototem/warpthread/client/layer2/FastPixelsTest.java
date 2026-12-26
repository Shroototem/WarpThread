package shroototem.warpthread.client.layer2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class FastPixelsTest {
	@Test
	void computeTransparencyFlagsMatchesReference() {
		Random rng = new Random(17);
		for (int kind = 0; kind < 4; kind++) {
			int w = 16;
			int h = 16;
			int[] pixels = new int[w * h];
			for (int i = 0; i < pixels.length; i++) {
				int alpha;
				if (kind == 0) {
					alpha = 255;
				} else if (kind == 1) {
					alpha = (i % 5 == 0) ? 0 : 255;
				} else if (kind == 2) {
					alpha = (i % 7 == 0) ? 128 : 255;
				} else {
					int r = rng.nextInt(3);
					alpha = r == 0 ? 0 : (r == 1 ? 1 + rng.nextInt(254) : 255);
				}
				pixels[i] = (alpha << 24) | (rng.nextInt(0x1000000));
			}
			ByteBuffer buf = MemoryUtil.memAlloc(w * h * 4);
			try {
				long ptr = MemoryUtil.memAddress(buf);
				for (int i = 0; i < pixels.length; i++) {
					MemoryUtil.memPutInt(ptr + i * 4L, pixels[i]);
				}
				boolean expTrans = false;
				boolean expTransl = false;
				for (int y = 2; y < 14; y++) {
					for (int x = 3; x < 15; x++) {
						int a = pixels[x + y * w] >>> 24;
						if (a == 0) {
							expTrans = true;
						} else if (a != 255) {
							expTransl = true;
						}
					}
				}
				int expected = (expTrans ? 1 : 0) | (expTransl ? 2 : 0);
				assertEquals(expected, FastPixels.computeTransparencyFlags(ptr, w, 3, 2, 15, 14));
			} finally {
				MemoryUtil.memFree(buf);
			}
		}
	}

	@Test
	void solidifyMatchesVanillaBfsBitForBit() {
		Random rng = new Random(42);
		for (int round = 0; round < 30; round++) {
			int w = 1 + rng.nextInt(24);
			int h = 1 + rng.nextInt(24);
			int[] src = new int[w * h];
			int mode = round % 4;
			for (int i = 0; i < src.length; i++) {
				int alpha = mode == 0 ? 255 : (mode == 1 ? 0 : (rng.nextInt(4) == 0 ? 0 : 1 + rng.nextInt(255)));
				src[i] = (alpha << 24) | rng.nextInt(0x1000000);
			}
			int[] expected = referenceSolidify(src.clone(), w, h);

			ByteBuffer buf = MemoryUtil.memAlloc(w * h * 4);
			try {
				long ptr = MemoryUtil.memAddress(buf);
				for (int i = 0; i < src.length; i++) {
					MemoryUtil.memPutInt(ptr + i * 4L, src[i]);
				}
				FastPixels.solidifyRgba(ptr, w, h);
				int[] actual = new int[w * h];
				for (int i = 0; i < actual.length; i++) {
					actual[i] = MemoryUtil.memGetInt(ptr + i * 4L);
				}
				assertArrayEquals(expected, actual, "round " + round + " (" + w + "x" + h + ")");
			} finally {
				MemoryUtil.memFree(buf);
			}
		}
	}

	@Test
	void alphaCoverageAndScalingMatchVanillaBitForBit() {
		Random rng = new Random(123);
		for (int round = 0; round < 20; round++) {
			int w = 4 + rng.nextInt(16);
			int h = 4 + rng.nextInt(16);
			int[] src = new int[w * h];
			for (int i = 0; i < src.length; i++) {
				int r = rng.nextInt(5);
				int alpha = r == 0 ? 0 : (r == 1 ? 255 : rng.nextInt(256));
				src[i] = (alpha << 24) | rng.nextInt(0x1000000);
			}
			float cutoff = 0.5f;
			float desired = referenceCoverage(src, w, h, cutoff, 1.0f);
			int[] expected = referenceScaleAlpha(src.clone(), w, h, desired * 0.85f, cutoff, 0.1f);

			ByteBuffer buf = MemoryUtil.memAlloc(w * h * 4);
			try {
				long ptr = MemoryUtil.memAddress(buf);
				for (int i = 0; i < src.length; i++) {
					MemoryUtil.memPutInt(ptr + i * 4L, src[i]);
				}
				assertEquals(desired, FastPixels.alphaTestCoverage(ptr, w, h, cutoff, 1.0f));
				FastPixels.scaleAlphaToCoverage(ptr, w, h, desired * 0.85f, cutoff, 0.1f);
				int[] actual = new int[w * h];
				for (int i = 0; i < actual.length; i++) {
					actual[i] = MemoryUtil.memGetInt(ptr + i * 4L);
				}
				assertArrayEquals(expected, actual, "round " + round);
			} finally {
				MemoryUtil.memFree(buf);
			}
		}
	}

	private static int[] referenceSolidify(int[] pixels, int w, int h) {
		int[] colors = new int[w * h];
		int[] dist = new int[w * h];
		Arrays.fill(dist, Integer.MAX_VALUE);
		int[] queue = new int[w * h * 2];
		int head = 0;
		int tail = 0;
		for (int x = 0; x < w; x++) {
			for (int y = 0; y < h; y++) {
				int p = pixels[x + y * w];
				if ((p >>> 24) != 0) {
					int packed = x + y * w;
					dist[packed] = 0;
					colors[packed] = p;
					queue[tail++] = packed;
				}
			}
		}
		int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
		while (head < tail) {
			int cur = queue[head++];
			int cx = cur % w;
			int cy = cur / w;
			for (int[] d : dirs) {
				int nx = cx + d[0];
				int ny = cy + d[1];
				if (nx >= 0 && ny >= 0 && nx < w && ny < h) {
					int nIdx = nx + ny * w;
					if (dist[nIdx] > dist[cur] + 1) {
						dist[nIdx] = dist[cur] + 1;
						colors[nIdx] = colors[cur];
						queue[tail++] = nIdx;
					}
				}
			}
		}
		for (int x = 0; x < w; x++) {
			for (int y = 0; y < h; y++) {
				int idx = x + y * w;
				if ((pixels[idx] >>> 24) == 0) {
					pixels[idx] = colors[idx] & 0x00FFFFFF;
				}
			}
		}
		return pixels;
	}

	private static float referenceCoverage(int[] pixels, int w, int h, float cutoff, float scale) {
		float total = 0.0f;
		for (int y = 0; y < h - 1; y++) {
			for (int x = 0; x < w - 1; x++) {
				float a00 = clamp01(((pixels[x + y * w] >>> 24) / 255.0f) * scale);
				float a10 = clamp01(((pixels[(x + 1) + y * w] >>> 24) / 255.0f) * scale);
				float a01 = clamp01(((pixels[x + (y + 1) * w] >>> 24) / 255.0f) * scale);
				float a11 = clamp01(((pixels[(x + 1) + (y + 1) * w] >>> 24) / 255.0f) * scale);
				float passed = 0.0f;
				for (int sy = 0; sy < 4; sy++) {
					float fy = (sy + 0.5f) / 4.0f;
					for (int sx = 0; sx < 4; sx++) {
						float fx = (sx + 0.5f) / 4.0f;
						float v = a00 * (1.0f - fx) * (1.0f - fy) + a10 * fx * (1.0f - fy)
							+ a01 * (1.0f - fx) * fy + a11 * fx * fy;
						if (v > cutoff) {
							passed += 1.0f;
						}
					}
				}
				total += passed / 16.0f;
			}
		}
		return total / (float) ((w - 1) * (h - 1));
	}

	private static int[] referenceScaleAlpha(int[] pixels, int w, int h, float desired, float cutoff, float bias) {
		float minS = 0.0f;
		float maxS = 4.0f;
		float s = 1.0f;
		float bestS = 1.0f;
		float bestDiff = Float.MAX_VALUE;
		for (int i = 0; i < 5; i++) {
			float c = referenceCoverage(pixels, w, h, cutoff, s);
			float d = Math.abs(c - desired);
			if (d < bestDiff) {
				bestDiff = d;
				bestS = s;
			}
			if (c < desired) {
				minS = s;
			} else if (c > desired) {
				maxS = s;
			} else {
				break;
			}
			s = (minS + maxS) * 0.5f;
		}
		for (int i = 0; i < pixels.length; i++) {
			float a = clamp01(((pixels[i] >>> 24) / 255.0f) * bestS + bias + 0.025f);
			int ab = (int) Math.floor(a * 255.0f);
			pixels[i] = (ab << 24) | (pixels[i] & 0x00FFFFFF);
		}
		return pixels;
	}

	private static float clamp01(float v) {
		return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
	}
}
