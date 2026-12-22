package shroototem.warpthread.layer0;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class LayerState {
	private final Map<LayerId, AtomicBoolean> enabledFlags = new EnumMap<>(LayerId.class);
	private final ConcurrentHashMap<LayerId, String> disableReasons = new ConcurrentHashMap<>();

	public LayerState() {
		for (LayerId layer : LayerId.values()) {
			this.enabledFlags.put(layer, new AtomicBoolean(true));
		}
	}

	public boolean isEnabled(LayerId layer) {
		AtomicBoolean flag = this.enabledFlags.get(layer);
		return flag != null && flag.get();
	}

	public void enable(LayerId layer) {
		AtomicBoolean flag = this.enabledFlags.get(layer);
		if (flag != null) {
			flag.set(true);
			this.disableReasons.remove(layer);
		}
	}

	public void disable(LayerId layer, String reason) {
		if (layer == LayerId.LAYER_0_CORE) {
			return;
		}
		AtomicBoolean flag = this.enabledFlags.get(layer);
		if (flag != null) {
			flag.set(false);
			if (reason != null && !reason.isBlank()) {
				this.disableReasons.put(layer, reason);
			}
		}
	}

	public void disableAllOptimizations(String reason) {
		for (LayerId layer : LayerId.values()) {
			if (layer != LayerId.LAYER_0_CORE) {
				disable(layer, reason);
			}
		}
	}

	public Optional<String> getDisableReason(LayerId layer) {
		return Optional.ofNullable(this.disableReasons.get(layer));
	}
}
