package shroototem.warpthread.layer0;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.AbstractMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import net.neoforged.bus.GeneratedEventListener;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.EventListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Replaces the copy-on-every-write {@code HashMap.putAll} inside NeoForge's {@code LockHelper} with a
 * {@link ConcurrentHashMap} and a zero-copy read view whose {@code putAll(backingMap)} is a no-op.
 *
 * <p>With hundreds of mods registering thousands of event listeners in parallel, {@code LockHelper.getReadMap()}
 * copies the entire map under a global lock after every single insert (and without double-checking under the
 * lock), turning parallel listener registration into O(N^2) lock contention. Replacing {@code backingMap} and
 * {@code mapConstructor} keeps exact semantics while making reads lock-free and snapshots O(1).
 */
public final class FastBusLockHelper {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final String LOCK_HELPER_CLASS = "net.neoforged.bus.LockHelper";
	private static final String EVENT_LISTENER_FACTORY_CLASS = "net.neoforged.bus.EventListenerFactory";
	private static final String EVENT_BUS_CLASS = "net.neoforged.bus.EventBus";
	private static final String MOD_BUS_EVENT_CLASS = "net.neoforged.fml.event.IModBusEvent";

	private static final MethodType STATIC_HANDLER = MethodType.methodType(void.class, Event.class);
	private static final MethodType INSTANCE_HANDLER = MethodType.methodType(void.class, Object.class, Event.class);
	private static final MethodHandle INSTANCE_CTOR = findInstanceCtor();
	private static final Class<?> MOD_BUS_EVENT_TYPE = resolveModBusEventType();

	private FastBusLockHelper() {
	}

	private static MethodHandle findInstanceCtor() {
		try {
			return MethodHandles.lookup().findConstructor(
				DirectInstanceListener.class,
				MethodType.methodType(void.class, MethodHandle.class, Object.class)
			);
		} catch (Throwable t) {
			return null;
		}
	}

	private static Class<?> resolveModBusEventType() {
		try {
			return Class.forName(MOD_BUS_EVENT_CLASS, false, FastBusLockHelper.class.getClassLoader());
		} catch (Throwable ignored) {
			return null;
		}
	}

	/** Optimizes the global {@code EventListenerFactory.eventListenerFactories} map. */
	public static boolean optimizeEventListenerFactories() {
		try {
			Class<?> factoryClass = Class.forName(EVENT_LISTENER_FACTORY_CLASS, true, FastBusLockHelper.class.getClassLoader());
			Object helper = field(factoryClass, "eventListenerFactories").get(null);
			return optimize(helper, true);
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] Could not optimize EventListenerFactory lock helper", t);
			return false;
		}
	}

	/** Optimizes an {@code EventBus}'s {@code listenerLists} {@code LockHelper}, if present. */
	public static boolean optimizeEventBus(Object eventBus) {
		if (eventBus == null) {
			return false;
		}
		try {
			Class<?> busClass = eventBus.getClass();
			while (busClass != null && !EVENT_BUS_CLASS.equals(busClass.getName())) {
				busClass = busClass.getSuperclass();
			}
			if (busClass == null) {
				return false;
			}
			Object helper = field(busClass, "listenerLists").get(eventBus);
			return optimize(helper);
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] Could not optimize EventBus lock helper", t);
			return false;
		}
	}

	/**
	 * Converts a {@code net.neoforged.bus.LockHelper} instance in place to back onto a
	 * {@link ConcurrentHashMap} with a zero-copy read view. Safe to call multiple times.
	 */
	@SuppressWarnings("unchecked")
	public static boolean optimize(Object lockHelper) {
		return optimize(lockHelper, false);
	}

	@SuppressWarnings("unchecked")
	private static boolean optimize(Object lockHelper, boolean synthesizeModBusListeners) {
		if (lockHelper == null || !LOCK_HELPER_CLASS.equals(lockHelper.getClass().getName())) {
			return false;
		}
		try {
			Class<?> helperClass = lockHelper.getClass();
			Field lockField = field(helperClass, "lock");
			Field backingField = field(helperClass, "backingMap");
			Field constructorField = field(helperClass, "mapConstructor");
			Field viewField = field(helperClass, "readOnlyView");
			Object monitor = lockField.get(lockHelper);
			if (monitor == null) {
				return false;
			}
			synchronized (monitor) {
				Object currentBacking = backingField.get(lockHelper);
				if (!(currentBacking instanceof Map<?, ?> oldMap) || oldMap instanceof ConcurrentHashMap<?, ?>) {
					return false;
				}
				ConcurrentHashMap<Object, Object> liveMap = new ConcurrentHashMap<>(Math.max(64, oldMap.size() * 2));
				for (Map.Entry<?, ?> entry : oldMap.entrySet()) {
					if (entry.getKey() == null || entry.getValue() == null) {
						return false;
					}
					liveMap.put(entry.getKey(), entry.getValue());
				}
				NoOpPutAllView<Object, Object> view = synthesizeModBusListeners && INSTANCE_CTOR != null
					? new DirectModBusListenerView(liveMap)
					: new NoOpPutAllView<>(liveMap);
				IntFunction<Map<Object, Object>> constructor = size -> view;
				backingField.set(lockHelper, liveMap);
				constructorField.set(lockHelper, constructor);
				viewField.set(lockHelper, view);
				return true;
			}
		} catch (Throwable t) {
			LOGGER.debug("[WarpThread] Could not optimize LockHelper instance", t);
			return false;
		}
	}

	static MethodHandle createDirectListenerFactory(Method method) {
		if (method == null || INSTANCE_CTOR == null || method.getParameterCount() != 1) {
			return null;
		}
		try {
			method.setAccessible(true);
			boolean isStatic = Modifier.isStatic(method.getModifiers());
			MethodHandle mh = MethodHandles.lookup().unreflect(method)
				.asType(isStatic ? STATIC_HANDLER : INSTANCE_HANDLER);
			if (isStatic) {
				return MethodHandles.constant(EventListener.class, new DirectStaticListener(mh));
			}
			return MethodHandles.insertArguments(INSTANCE_CTOR, 0, mh);
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static boolean isOneShotModBusListener(Method method) {
		if (method.getParameterCount() != 1) {
			return false;
		}
		Class<?> paramType = method.getParameterTypes()[0];
		Class<?> modBusEvent = MOD_BUS_EVENT_TYPE;
		if (modBusEvent != null) {
			return modBusEvent.isAssignableFrom(paramType);
		}
		// Fallback check by interface name if IModBusEvent lives in a child loader.
		return implementsInterfaceByName(paramType, MOD_BUS_EVENT_CLASS);
	}

	private static boolean implementsInterfaceByName(Class<?> type, String interfaceName) {
		for (Class<?> cur = type; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
			for (Class<?> iface : cur.getInterfaces()) {
				if (interfaceName.equals(iface.getName()) || implementsInterfaceByName(iface, interfaceName)) {
					return true;
				}
			}
		}
		return false;
	}

	@SuppressWarnings("unchecked")
	private static <E extends Throwable> E sneakyThrow(Throwable t) throws E {
		throw (E) t;
	}

	private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	/**
	 * Read-through view of {@link #liveMap} whose {@link #putAll(Map)} is a no-op when called with
	 * {@code liveMap} itself by {@code LockHelper.getReadMap()}.
	 */
	private static class NoOpPutAllView<K, V> extends AbstractMap<K, V> {
		protected final ConcurrentHashMap<K, V> liveMap;

		NoOpPutAllView(ConcurrentHashMap<K, V> liveMap) {
			this.liveMap = liveMap;
		}

		@Override
		public V get(Object key) {
			return key == null ? null : this.liveMap.get(key);
		}

		@Override
		public boolean containsKey(Object key) {
			return key != null && this.liveMap.containsKey(key);
		}

		@Override
		public int size() {
			return this.liveMap.size();
		}

		@Override
		public boolean isEmpty() {
			return this.liveMap.isEmpty();
		}

		@Override
		public Set<Entry<K, V>> entrySet() {
			return this.liveMap.entrySet();
		}

		@Override
		public Set<K> keySet() {
			return this.liveMap.keySet();
		}

		@Override
		public Collection<V> values() {
			return this.liveMap.values();
		}

		@Override
		public void forEach(BiConsumer<? super K, ? super V> action) {
			this.liveMap.forEach(action);
		}

		@Override
		public void putAll(Map<? extends K, ? extends V> m) {
			if (m != null && m != this.liveMap) {
				this.liveMap.putAll(m);
			}
		}
	}

	/**
	 * View for {@code EventListenerFactory.eventListenerFactories} that constructs direct {@link MethodHandle}
	 * wrappers for one-shot {@code IModBusEvent} listeners without generating ASM hidden classes or acquiring
	 * the global {@code LockHelper} monitor. Gameplay events still use NeoForge's ConstantDynamic hidden classes.
	 */
	private static final class DirectModBusListenerView extends NoOpPutAllView<Object, Object> {
		DirectModBusListenerView(ConcurrentHashMap<Object, Object> liveMap) {
			super(liveMap);
		}

		@Override
		public Object get(Object key) {
			if (key == null) {
				return null;
			}
			Object existing = this.liveMap.get(key);
			if (existing != null) {
				return existing;
			}
			if (key instanceof Method method && isOneShotModBusListener(method)) {
				MethodHandle direct = createDirectListenerFactory(method);
				if (direct != null) {
					Object prev = this.liveMap.putIfAbsent(method, direct);
					return prev != null ? prev : direct;
				}
			}
			return null;
		}
	}

	private static final class DirectStaticListener extends GeneratedEventListener {
		private final MethodHandle target;

		DirectStaticListener(MethodHandle target) {
			this.target = target;
		}

		@Override
		public void invoke(Event event) {
			try {
				this.target.invokeExact(event);
			} catch (Throwable t) {
				throw sneakyThrow(t);
			}
		}
	}

	private static final class DirectInstanceListener extends GeneratedEventListener {
		private final MethodHandle target;
		private final Object instance;

		DirectInstanceListener(MethodHandle target, Object instance) {
			this.target = target;
			this.instance = instance;
		}

		@Override
		public void invoke(Event event) {
			try {
				this.target.invokeExact(this.instance, event);
			} catch (Throwable t) {
				throw sneakyThrow(t);
			}
		}
	}
}
