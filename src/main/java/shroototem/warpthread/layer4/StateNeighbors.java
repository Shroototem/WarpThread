package shroototem.warpthread.layer4;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Tells every state of a block which state it turns into when one property changes. The game looks each of
 * them up by its list of values. This gives the states numbers instead and finds them by counting.
 */
public final class StateNeighbors {
	private StateNeighbors() {
	}

	/**
	 * Hands every state its table: per property, the states for each value of it, like the game's own.
	 *
	 * @return false, with nothing handed out, if the states are not the full set of combinations
	 */
	public static <S extends StateHolder<?, S>> boolean link(
		Map<List<Comparable<?>>, S> states, Collection<Property<?>> properties, BiConsumer<S, StateHolder<?, ?>[][]> setter
	) {
		Property<?>[] keys = properties.toArray(Property<?>[]::new);
		List<?>[] values = new List<?>[keys.length];
		int[] step = new int[keys.length];
		long total = 1L;
		for (int i = keys.length - 1; i >= 0; i--) {
			values[i] = keys[i].getPossibleValues();
			step[i] = (int) total;
			total *= values[i].size();
			if (total > states.size()) {
				return false;
			}
		}
		if (total != states.size()) {
			return false;
		}
		StateHolder<?, ?>[] numbered = new StateHolder<?, ?>[states.size()];
		for (Map.Entry<List<Comparable<?>>, S> entry : states.entrySet()) {
			int number = 0;
			for (int i = 0; i < keys.length; i++) {
				int index = indexOf(keys[i], values[i], entry.getKey().get(i));
				if (index < 0) {
					return false;
				}
				number += index * step[i];
			}
			if (numbered[number] != null) {
				return false;
			}
			numbered[number] = entry.getValue();
		}
		StateHolder<?, ?>[][][] tables = new StateHolder<?, ?>[numbered.length][keys.length][];
		for (int i = 0; i < keys.length; i++) {
			int size = values[i].size();
			for (int number = 0; number < numbered.length; number++) {
				if (number / step[i] % size != 0) {
					continue;
				}
				StateHolder<?, ?>[] row = new StateHolder<?, ?>[size];
				for (int k = 0; k < size; k++) {
					row[k] = numbered[number + k * step[i]];
					tables[number + k * step[i]][i] = row;
				}
			}
		}
		for (int number = 0; number < numbered.length; number++) {
			@SuppressWarnings("unchecked")
			S state = (S) numbered[number];
			setter.accept(state, tables[number]);
		}
		return true;
	}

	@SuppressWarnings("unchecked")
	private static <T extends Comparable<T>> int indexOf(Property<T> property, List<?> values, Comparable<?> value) {
		int index = property.getInternalIndex((T) value);
		return index >= 0 && index < values.size() && values.get(index).equals(value) ? index : -1;
	}
}
