package shroototem.warpthread.early;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import cpw.mods.modlauncher.Launcher;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

class LauncherPatchTest {
	/** Fails if this version of the launcher does the step in another way than the ones before. */
	@Test
	@SuppressWarnings({"unchecked", "rawtypes"})
	void buildsTheClassLoaderLikeThisLauncher() throws Throwable {
		Constructor<Launcher> constructor = Launcher.class.getDeclaredConstructor();
		constructor.setAccessible(true);
		try {
			constructor.newInstance();
		} catch (InvocationTargetException e) {
			// NeoForge's launcher stops halfway without the layer that is missing here. What it has by then is enough.
			assertInstanceOf(NoSuchElementException.class, e.getCause());
		}
		Launcher launcher = Launcher.INSTANCE;
		Object layers = field(launcher, "moduleLayerHandler");

		// Without the real start, the launcher does not know the layer of its own classes, and nothing is above the mods.
		Map completed = (Map) field(layers, "completedLayers");
		Constructor<?> info = Class.forName("cpw.mods.modlauncher.ModuleLayerHandler$LayerInfo").getDeclaredConstructors()[0];
		info.setAccessible(true);
		Object boot = completed.values().iterator().next();
		Method loaderOf = boot.getClass().getDeclaredMethod("cl");
		loaderOf.setAccessible(true);
		Object bootInfo = info.newInstance(ModuleLayer.boot(), loaderOf.invoke(boot));
		for (Object layer : completed.keySet().iterator().next().getClass().getEnumConstants()) {
			if (!layer.toString().equals("GAME")) {
				completed.put(layer, bootInfo);
			}
		}

		Object current = field(launcher, "transformationServicesHandler");
		if (current == null) {
			current = create("TransformationServicesHandler", create("TransformStore"), layers);
			ModuleGraph.set(Launcher.class, "environment", launcher, create("Environment", launcher));
		}
		Object copy = LauncherPatch.replacement(layers.getClass(), current);
		assertSame(current.getClass(), copy.getClass().getSuperclass());
		Method build = Arrays.stream(current.getClass().getDeclaredMethods())
			.filter(method -> method.getName().equals("buildTransformingClassLoader")).findFirst().orElseThrow();
		build.setAccessible(true);
		Object[] arguments = new Object[build.getParameterCount()];
		for (int i = 0; i < arguments.length; i++) {
			for (Field field : Launcher.class.getDeclaredFields()) {
				if (field.getType() == build.getParameterTypes()[i]) {
					arguments[i] = field(launcher, field.getName());
				}
			}
		}
		LauncherPatch.failure = null;
		Object loader = build.invoke(copy, arguments);
		assertNull(LauncherPatch.failure, () -> "Started over: " + LauncherPatch.failure);
		assertEquals("cpw.mods.modlauncher.TransformingClassLoader", loader.getClass().getName());
		assertEquals(4, completed.size());
	}

	private static Object create(String type, Object... arguments) throws ReflectiveOperationException {
		Constructor<?> constructor = Arrays.stream(Class.forName("cpw.mods.modlauncher." + type).getDeclaredConstructors())
			.filter(candidate -> candidate.getParameterCount() == arguments.length).findFirst().orElseThrow();
		constructor.setAccessible(true);
		return constructor.newInstance(arguments);
	}

	private static Object field(Object on, String name) throws ReflectiveOperationException {
		Field field = on.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(on);
	}
}
