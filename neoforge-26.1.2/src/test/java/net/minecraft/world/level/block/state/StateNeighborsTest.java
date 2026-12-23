package net.minecraft.world.level.block.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.junit.jupiter.api.Test;
import shroototem.warpthread.layer4.StateNeighbors;

/** Lives in the game's package because the builder's parts are not public. */
class StateNeighborsTest {
	private static final class State extends StateHolder<Object, State> {
		private State(Object owner, Property<?>[] keys, Comparable<?>[] values) {
			super(owner, keys, values);
		}
	}

	@Test
	void givesTheSameTablesAsTheGame() throws Exception {
		check(BooleanProperty.create("lit"), IntegerProperty.create("age", 3, 9));
		check(EnumProperty.create("half", Half.class), EnumProperty.create("shape", StairsShape.class),
			BooleanProperty.create("waterlogged"), IntegerProperty.create("level", 0, 4));
		// Not all values of the enum, and in another order.
		check(EnumProperty.create("shape", StairsShape.class, StairsShape.OUTER_LEFT, StairsShape.STRAIGHT), BooleanProperty.create("a"));
	}

	@Test
	void leavesIncompleteStatesToTheGame() throws Exception {
		Property<?>[] properties = {BooleanProperty.create("a"), BooleanProperty.create("b")};
		StateDefinition<Object, State> definition = definition(properties);
		Map<List<Comparable<?>>, State> states = byValues(definition);
		states.remove(states.keySet().iterator().next());
		assertFalse(StateNeighbors.link(states, definition.getProperties(), (state, table) -> {
			throw new AssertionError();
		}));
	}

	private static void check(Property<?>... properties) throws Exception {
		StateDefinition<Object, State> definition = definition(properties);
		Map<State, StateHolder<?, ?>[][]> tables = new HashMap<>();
		assertTrue(StateNeighbors.link(byValues(definition), definition.getProperties(), tables::put));
		assertEquals(definition.getPossibleStates().size(), tables.size());
		Field field = StateHolder.class.getDeclaredField("neighbors");
		field.setAccessible(true);
		for (State state : definition.getPossibleStates()) {
			Object[][] expected = (Object[][]) field.get(state);
			Object[][] actual = tables.get(state);
			assertEquals(expected.length, actual.length);
			for (int i = 0; i < expected.length; i++) {
				assertEquals(expected[i].length, actual[i].length);
				for (int k = 0; k < expected[i].length; k++) {
					assertSame(expected[i][k], actual[i][k]);
				}
			}
		}
	}

	private static StateDefinition<Object, State> definition(Property<?>... properties) {
		return new StateDefinition.Builder<Object, State>("block").add(properties).create(owner -> null, State::new);
	}

	private static Map<List<Comparable<?>>, State> byValues(StateDefinition<Object, State> definition) {
		Map<List<Comparable<?>>, State> states = new HashMap<>();
		for (State state : definition.getPossibleStates()) {
			List<Comparable<?>> values = new ArrayList<>();
			for (Property<?> property : definition.getProperties()) {
				values.add(state.getValue(property));
			}
			states.put(values, state);
		}
		return states;
	}
}
