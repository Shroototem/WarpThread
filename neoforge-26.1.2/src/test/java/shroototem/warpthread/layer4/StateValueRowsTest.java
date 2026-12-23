package shroototem.warpthread.layer4;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StateValueRowsTest {
	@Test
	void givesTheSameRowsAndReusesThemForTheSameLists() {
		List<Boolean> bools = List.of(true, false);
		List<Integer> numbers = IntImmutableList.of(0, 1, 2, 300);
		List<String> names = ImmutableList.of("north", "south", "up");
		List<List<? extends Comparable<?>>> values = List.of(bools, numbers, names);
		List<List<Comparable<?>>> rows = StateValueRows.product(values);
		assertEquals(Lists.<Comparable<?>>cartesianProduct(values), rows);
		assertSame(rows, StateValueRows.product(new ArrayList<>(values)));
		// The game copies every row, which costs nothing if it cannot change.
		assertSame(rows.get(3), List.copyOf(rows.get(3)));
		assertEquals(Lists.<Comparable<?>>cartesianProduct(List.of(names, bools)), StateValueRows.<Comparable<?>>product(List.of(names, bools)));
	}

	@Test
	void doesNotKeepListsThatCanChange() {
		List<Integer> changing = new ArrayList<>(List.of(1, 2));
		List<List<Integer>> values = List.of(List.of(5, 6), changing);
		List<List<Integer>> before = StateValueRows.product(values);
		changing.add(3);
		List<List<Integer>> after = StateValueRows.product(values);
		assertNotSame(before, after);
		assertEquals(6, after.size());
	}
}
