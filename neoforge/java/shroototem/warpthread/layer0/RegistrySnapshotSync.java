package shroototem.warpthread.layer0;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class RegistrySnapshotSync {
	private static volatile CompletableFuture<?> vanillaFuture;
	private static volatile Consumer<Object> vanillaSetter;
	private static volatile CompletableFuture<?> frozenFuture;
	private static volatile Consumer<Object> frozenSetter;

	private RegistrySnapshotSync() {
	}

	public static <T> void startVanillaAsync(Supplier<T> supplier, Consumer<T> setter) {
		@SuppressWarnings("unchecked")
		Consumer<Object> erasedSetter = (Consumer<Object>) setter;
		vanillaSetter = erasedSetter;
		vanillaFuture = CompletableFuture.supplyAsync(() -> {
			Thread t = Thread.currentThread();
			String prev = t.getName();
			t.setName("WarpThread-VanillaSnapshot");
			try {
				return GameLoader.supply(supplier).get();
			} finally {
				t.setName(prev);
			}
		});
	}

	public static <T> void startFrozenAsync(Supplier<T> supplier, Consumer<T> setter) {
		@SuppressWarnings("unchecked")
		Consumer<Object> erasedSetter = (Consumer<Object>) setter;
		frozenSetter = erasedSetter;
		frozenFuture = CompletableFuture.supplyAsync(() -> {
			Thread t = Thread.currentThread();
			String prev = t.getName();
			t.setName("WarpThread-FrozenSnapshot");
			try {
				return GameLoader.supply(supplier).get();
			} finally {
				t.setName(prev);
			}
		});
	}

	public static void awaitVanillaSnapshot() {
		CompletableFuture<?> future = vanillaFuture;
		Consumer<Object> setter = vanillaSetter;
		if (future != null) {
			Object value = future.join();
			if (setter != null) {
				setter.accept(value);
			}
			vanillaFuture = null;
			vanillaSetter = null;
		}
	}

	public static void awaitFrozenSnapshot() {
		CompletableFuture<?> future = frozenFuture;
		Consumer<Object> setter = frozenSetter;
		if (future != null) {
			Object value = future.join();
			if (setter != null) {
				setter.accept(value);
			}
			frozenFuture = null;
			frozenSetter = null;
		}
	}
}
