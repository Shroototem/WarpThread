package shroototem.warpthread.layer4;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Defers constructing a {@link net.minecraft.world.level.block.state.StateDefinition}'s DFU {@link MapCodec} chain
 * until the first time the codec is actually used for serialization, deserialization, or key inspection.
 */
public final class LazyStateMapCodec<S> extends MapCodec<S> {
	private Supplier<MapCodec<S>> factory;
	private volatile MapCodec<S> delegate;

	public LazyStateMapCodec(Supplier<MapCodec<S>> factory) {
		this.factory = factory;
	}

	private MapCodec<S> resolve() {
		MapCodec<S> codec = this.delegate;
		if (codec != null) {
			return codec;
		}
		synchronized (this) {
			codec = this.delegate;
			if (codec == null) {
				codec = this.factory.get();
				this.delegate = codec;
				this.factory = null;
			}
			return codec;
		}
	}

	@Override
	public <T> Stream<T> keys(DynamicOps<T> ops) {
		return resolve().keys(ops);
	}

	@Override
	public <T> DataResult<S> decode(DynamicOps<T> ops, MapLike<T> input) {
		return resolve().decode(ops, input);
	}

	@Override
	public <T> RecordBuilder<T> encode(S input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
		return resolve().encode(input, ops, prefix);
	}

	@Override
	public String toString() {
		return resolve().toString();
	}
}
