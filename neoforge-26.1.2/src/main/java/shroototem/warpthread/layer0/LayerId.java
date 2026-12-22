package shroototem.warpthread.layer0;

public enum LayerId {
	LAYER_0_CORE("Layer 0 (Core/Profiler/Watchdog)"),
	LAYER_1_VFS("Layer 1 (Persistent VFS Index)"),
	LAYER_2_ATLAS("Layer 2 (Atlas Cache & Startup Trims)"),
	LAYER_3_PREFETCH("Layer 3 (Background Class Prefetch)"),
	LAYER_4_MODELS("Layer 4 (On-Demand Model Baking)"),
	LAYER_5_BYTECODE("Layer 5 (Post-Mixin Bytecode Cache)");

	private final String displayName;

	LayerId(String displayName) {
		this.displayName = displayName;
	}

	public String displayName() {
		return this.displayName;
	}
}
