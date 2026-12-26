package shroototem.warpthread.layer4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class ShapeJoinCacheTest {
	@Test
	void shapeKeyAndJoinKeyCompareByContent() {
		ShapeJoinCache.ShapeKey a1 = new ShapeJoinCache.ShapeKey(true, 2, 2, 2, new long[]{0b10101L}, null, null, null);
		ShapeJoinCache.ShapeKey a2 = new ShapeJoinCache.ShapeKey(true, 2, 2, 2, new long[]{0b10101L}, null, null, null);
		ShapeJoinCache.ShapeKey b = new ShapeJoinCache.ShapeKey(true, 2, 2, 2, new long[]{0b10111L}, null, null, null);
		assertEquals(a1, a2);
		assertEquals(a1.hashCode(), a2.hashCode());
		assertNotEquals(a1, b);

		ShapeJoinCache.ShapeKey arr1 = new ShapeJoinCache.ShapeKey(
			false, 1, 1, 1, new long[]{1L},
			new double[]{0.0, 0.5}, new double[]{0.0, 1.0}, new double[]{0.25, 0.75}
		);
		ShapeJoinCache.ShapeKey arr2 = new ShapeJoinCache.ShapeKey(
			false, 1, 1, 1, new long[]{1L},
			new double[]{0.0, 0.5}, new double[]{0.0, 1.0}, new double[]{0.25, 0.75}
		);
		ShapeJoinCache.ShapeKey arrDiff = new ShapeJoinCache.ShapeKey(
			false, 1, 1, 1, new long[]{1L},
			new double[]{0.0, 0.6}, new double[]{0.0, 1.0}, new double[]{0.25, 0.75}
		);
		assertEquals(arr1, arr2);
		assertEquals(arr1.hashCode(), arr2.hashCode());
		assertNotEquals(arr1, arrDiff);

		ShapeJoinCache.JoinKey j1 = new ShapeJoinCache.JoinKey(a1, arr1, 0b1110);
		ShapeJoinCache.JoinKey j2 = new ShapeJoinCache.JoinKey(a2, arr2, 0b1110);
		ShapeJoinCache.JoinKey jDiffOp = new ShapeJoinCache.JoinKey(a1, arr1, 0b1000);
		assertEquals(j1, j2);
		assertEquals(j1.hashCode(), j2.hashCode());
		assertNotEquals(j1, jDiffOp);
	}
}
