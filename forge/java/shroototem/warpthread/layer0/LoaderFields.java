package shroototem.warpthread.layer0;

import java.lang.reflect.Field;
import net.minecraftforge.unsafe.UnsafeHacks;

/** Reads and changes the loader's private fields, which its modules do not open for reflection. */
final class LoaderFields {
	private LoaderFields() {
	}

	static Object get(Class<?> owner, String name, Object from) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		return UnsafeHacks.getField(field, from);
	}

	static void set(Class<?> owner, String name, Object on, Object value) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		UnsafeHacks.setField(field, on, value);
	}
}
