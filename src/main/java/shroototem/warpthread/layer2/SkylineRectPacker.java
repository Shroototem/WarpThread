package shroototem.warpthread.layer2;

import java.util.Arrays;
import java.util.List;

public final class SkylineRectPacker {
	public record Item<T>(T entry, int width, int height) {
	}

	public record PackResult(int width, int height, int[] x, int[] y) {
	}

	private SkylineRectPacker() {
	}

	public static <T> PackResult pack(List<Item<T>> sortedItems, int maxWidth, int maxHeight) {
		int count = sortedItems.size();
		if (count == 0) {
			return new PackResult(0, 0, new int[0], new int[0]);
		}

		long totalArea = 0L;
		int maxItemW = 0;
		int maxItemH = 0;
		for (int i = 0; i < count; i++) {
			Item<T> item = sortedItems.get(i);
			int w = item.width();
			int h = item.height();
			if (w <= 0 || h <= 0) {
				return null;
			}
			if (w > maxItemW) {
				maxItemW = w;
			}
			if (h > maxItemH) {
				maxItemH = h;
			}
			totalArea += (long) w * h;
		}
		if (maxItemW <= 0 || maxItemH <= 0 || maxItemW > maxWidth || maxItemH > maxHeight) {
			return null;
		}

		int binW = smallestPowerOfTwo(maxItemW);
		int binH = smallestPowerOfTwo(maxItemH);
		if (binW > maxWidth || binH > maxHeight) {
			return null;
		}

		while ((long) binW * binH < totalArea) {
			if (binW <= binH && (long) binW * 2 <= maxWidth) {
				binW *= 2;
			} else if ((long) binH * 2 <= maxHeight) {
				binH *= 2;
			} else if ((long) binW * 2 <= maxWidth) {
				binW *= 2;
			} else {
				break;
			}
		}

		int[] placedX = new int[count];
		int[] placedY = new int[count];
		SkylineState state = new SkylineState(256);

		while (true) {
			int[] bounds = tryPack(sortedItems, binW, binH, placedX, placedY, state);
			if (bounds != null) {
				int finalW = Math.min(maxWidth, smallestPowerOfTwo(bounds[0]));
				int finalH = Math.min(maxHeight, smallestPowerOfTwo(bounds[1]));
				return new PackResult(finalW, finalH, placedX, placedY);
			}
			if (binW <= binH && (long) binW * 2 <= maxWidth) {
				binW *= 2;
			} else if ((long) binH * 2 <= maxHeight) {
				binH *= 2;
			} else if ((long) binW * 2 <= maxWidth) {
				binW *= 2;
			} else {
				return null;
			}
		}
	}

	public static int smallestPowerOfTwo(int v) {
		if (v <= 1) {
			return 1;
		}
		int n = v - 1;
		n |= n >>> 1;
		n |= n >>> 2;
		n |= n >>> 4;
		n |= n >>> 8;
		n |= n >>> 16;
		return n < 0 ? 1 : (n + 1);
	}

	private static <T> int[] tryPack(
		List<Item<T>> items,
		int binW,
		int binH,
		int[] placedX,
		int[] placedY,
		SkylineState state
	) {
		state.reset(binW);
		int usedMaxX = 0;
		int usedMaxY = 0;
		int count = items.size();

		for (int idx = 0; idx < count; idx++) {
			Item<T> item = items.get(idx);
			int w = item.width();
			int h = item.height();
			if (w > binW || h > binH) {
				return null;
			}

			int bestY = Integer.MAX_VALUE;
			int bestX = -1;
			int bestIdx = -1;

			int segCount = state.segCount;
			int[] segX = state.segX;
			int[] segY = state.segY;
			int[] segW = state.segW;

			for (int i = 0; i < segCount; i++) {
				int startX = segX[i];
				if (startX + w > binW) {
					break;
				}
				int y = 0;
				int covered = 0;
				for (int j = i; j < segCount; j++) {
					int sy = segY[j];
					if (sy > y) {
						y = sy;
						if (y >= bestY || y + h > binH) {
							y = Integer.MAX_VALUE;
							break;
						}
					}
					covered += segW[j];
					if (covered >= w) {
						break;
					}
				}
				if (covered >= w && y < bestY) {
					bestY = y;
					bestX = startX;
					bestIdx = i;
					if (bestY == 0) {
						break;
					}
				}
			}

			if (bestIdx < 0) {
				return null;
			}

			placedX[idx] = bestX;
			placedY[idx] = bestY;
			int right = bestX + w;
			int top = bestY + h;
			if (right > usedMaxX) {
				usedMaxX = right;
			}
			if (top > usedMaxY) {
				usedMaxY = top;
			}

			state.addSkylineLevel(bestIdx, bestX, top, w);
		}

		return new int[]{usedMaxX, usedMaxY};
	}

	private static final class SkylineState {
		int[] segX;
		int[] segY;
		int[] segW;
		int segCount;

		SkylineState(int initialCapacity) {
			this.segX = new int[initialCapacity];
			this.segY = new int[initialCapacity];
			this.segW = new int[initialCapacity];
		}

		void reset(int binW) {
			this.segX[0] = 0;
			this.segY[0] = 0;
			this.segW[0] = binW;
			this.segCount = 1;
		}

		private void ensureCapacity(int minCapacity) {
			if (minCapacity <= this.segX.length) {
				return;
			}
			int newCap = Math.max(this.segX.length * 2, minCapacity);
			this.segX = Arrays.copyOf(this.segX, newCap);
			this.segY = Arrays.copyOf(this.segY, newCap);
			this.segW = Arrays.copyOf(this.segW, newCap);
		}

		void addSkylineLevel(int bestIdx, int x, int top, int width) {
			int newEnd = x + width;
			int last = bestIdx;
			while (last < this.segCount && this.segX[last] + this.segW[last] <= newEnd) {
				last++;
			}

			if (last < this.segCount && this.segX[last] < newEnd) {
				int tailY = this.segY[last];
				int tailW = (this.segX[last] + this.segW[last]) - newEnd;
				if (last == bestIdx) {
					ensureCapacity(this.segCount + 1);
					int tailCount = this.segCount - (bestIdx + 1);
					if (tailCount > 0) {
						System.arraycopy(this.segX, bestIdx + 1, this.segX, bestIdx + 2, tailCount);
						System.arraycopy(this.segY, bestIdx + 1, this.segY, bestIdx + 2, tailCount);
						System.arraycopy(this.segW, bestIdx + 1, this.segW, bestIdx + 2, tailCount);
					}
					this.segX[bestIdx] = x;
					this.segY[bestIdx] = top;
					this.segW[bestIdx] = width;
					this.segX[bestIdx + 1] = newEnd;
					this.segY[bestIdx + 1] = tailY;
					this.segW[bestIdx + 1] = tailW;
					this.segCount++;
				} else {
					this.segX[bestIdx] = x;
					this.segY[bestIdx] = top;
					this.segW[bestIdx] = width;
					this.segX[last] = newEnd;
					this.segY[last] = tailY;
					this.segW[last] = tailW;
					int removeCount = last - (bestIdx + 1);
					if (removeCount > 0) {
						int tailCount = this.segCount - last;
						System.arraycopy(this.segX, last, this.segX, bestIdx + 1, tailCount);
						System.arraycopy(this.segY, last, this.segY, bestIdx + 1, tailCount);
						System.arraycopy(this.segW, last, this.segW, bestIdx + 1, tailCount);
						this.segCount -= removeCount;
					}
				}
			} else {
				this.segX[bestIdx] = x;
				this.segY[bestIdx] = top;
				this.segW[bestIdx] = width;
				int removeCount = last - (bestIdx + 1);
				if (removeCount > 0) {
					int tailCount = this.segCount - last;
					if (tailCount > 0) {
						System.arraycopy(this.segX, last, this.segX, bestIdx + 1, tailCount);
						System.arraycopy(this.segY, last, this.segY, bestIdx + 1, tailCount);
						System.arraycopy(this.segW, last, this.segW, bestIdx + 1, tailCount);
					}
					this.segCount -= removeCount;
				}
			}

			// Merge adjacent segments with identical height around bestIdx.
			if (bestIdx + 1 < this.segCount && this.segY[bestIdx] == this.segY[bestIdx + 1]) {
				this.segW[bestIdx] += this.segW[bestIdx + 1];
				int tailCount = this.segCount - (bestIdx + 2);
				if (tailCount > 0) {
					System.arraycopy(this.segX, bestIdx + 2, this.segX, bestIdx + 1, tailCount);
					System.arraycopy(this.segY, bestIdx + 2, this.segY, bestIdx + 1, tailCount);
					System.arraycopy(this.segW, bestIdx + 2, this.segW, bestIdx + 1, tailCount);
				}
				this.segCount--;
			}
			if (bestIdx > 0 && this.segY[bestIdx - 1] == this.segY[bestIdx]) {
				this.segW[bestIdx - 1] += this.segW[bestIdx];
				int tailCount = this.segCount - (bestIdx + 1);
				if (tailCount > 0) {
					System.arraycopy(this.segX, bestIdx + 1, this.segX, bestIdx, tailCount);
					System.arraycopy(this.segY, bestIdx + 1, this.segY, bestIdx, tailCount);
					System.arraycopy(this.segW, bestIdx + 1, this.segW, bestIdx, tailCount);
				}
				this.segCount--;
			}
		}
	}
}
