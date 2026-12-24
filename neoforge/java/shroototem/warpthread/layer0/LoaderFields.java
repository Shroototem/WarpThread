package shroototem.warpthread.layer0;

import java.lang.reflect.Field;
import sun.misc.Unsafe;

/** Reads and changes the loader's private fields, which its modules do not open for reflection. */
final class LoaderFields {
	private static final Unsafe UNSAFE;

	static {
		try {
			Field field = Unsafe.class.getDeclaredField("theUnsafe");
			field.setAccessible(true);
			UNSAFE = (Unsafe) field.get(null);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	private LoaderFields() {
	}

	static Object get(Class<?> owner, String name, Object from) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		return from == null
			? UNSAFE.getObject(UNSAFE.staticFieldBase(field), UNSAFE.staticFieldOffset(field))
			: UNSAFE.getObject(from, UNSAFE.objectFieldOffset(field));
	}

	static void set(Class<?> owner, String name, Object on, Object value) throws ReflectiveOperationException {
		Field field = owner.getDeclaredField(name);
		UNSAFE.putObjectVolatile(on, UNSAFE.objectFieldOffset(field), value);
	}
}
