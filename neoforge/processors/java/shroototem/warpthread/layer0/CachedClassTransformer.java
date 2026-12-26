package shroototem.warpthread.layer0;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.classloading.transformation.ClassHierarchyRecomputationContext;
import net.neoforged.fml.classloading.transformation.ClassProcessorAuditLog;
import net.neoforged.fml.classloading.transformation.ClassProcessorSet;
import net.neoforged.fml.classloading.transformation.ClassTransformer;
import net.neoforged.fml.common.asm.AccessTransformerService;
import net.neoforged.fml.loading.mixin.FMLMixinClassProcessor;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.objectweb.asm.Type;
import shroototem.warpthread.layer5.PostMixinBytecodeCache;

/**
 * Wraps FML's {@link ClassTransformer} with a fingerprinted, CRC-verified post-transformation bytecode cache
 * for classes touched only by pure AccessTransformer and/or Mixin processors.
 *
 * <p>Classes touched by any other {@link ClassProcessor} (such as coremods or enum extenders), partial
 * {@code stopBefore != null} queries, generated classes, and classes excluded by {@link PostMixinBytecodeCache}
 * safety checks always pass through FML's standard transformation pipeline.
 */
final class CachedClassTransformer extends ClassTransformer {
	private static final byte[] WARMUP_BYTES = new byte[]{(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE};

	private final ClassProcessorSet processors;
	private final Set<String> mixinLoadedClasses;
	private final ClassLoadRecorder recorder;
	private volatile PostMixinBytecodeCache cache;

	CachedClassTransformer(
		ClassProcessorSet processors,
		ClassProcessorAuditLog auditTrail,
		Set<String> mixinLoadedClasses,
		ClassLoadRecorder recorder
	) {
		super(processors, auditTrail);
		this.processors = processors;
		this.mixinLoadedClasses = mixinLoadedClasses;
		this.recorder = recorder;
	}

	void activate(PostMixinBytecodeCache bytecodeCache) {
		if (bytecodeCache == null) {
			this.cache = null;
			return;
		}
		// Load every helper class used on the hot path before publishing the cache to class-loading threads.
		bytecodeCache.lookup("shroototem.warpthread.NotCached", WARMUP_BYTES);
		BinaryHeader.computeCrc32(WARMUP_BYTES, 0, WARMUP_BYTES.length);
		this.cache = bytecodeCache;
	}

	void deactivate() {
		this.cache = null;
	}

	Set<String> cachedClassNames() {
		PostMixinBytecodeCache active = this.cache;
		return active == null ? Set.of() : active.cachedClassNames();
	}

	@Override
	public byte[] transform(
		byte[] input,
		String className,
		ProcessorName stopBefore,
		ClassHierarchyRecomputationContext recomputationContext
	) {
		if (stopBefore == null && input != null && input.length > 0 && className != null) {
			PostMixinBytecodeCache active = this.cache;
			if (active != null) {
				byte[] cached = null;
				try {
					cached = active.lookup(className, input);
				} catch (Throwable ignored) {
					// Fall back to standard transformation on any cache lookup failure.
				}
				if (cached != null) {
					if (this.mixinLoadedClasses != null) {
						this.mixinLoadedClasses.add(className);
					}
					if (this.recorder != null) {
						this.recorder.onClassLoad(Type.getObjectType(className.replace('.', '/')));
					}
					return cached;
				}
				byte[] transformed = super.transform(input, className, null, recomputationContext);
				if (transformed != null && transformed != input && !active.isExcluded(className) && isPureAtOrMixinOnly(className)) {
					try {
						active.recordTransformedAsync(className, input, transformed);
					} catch (Throwable ignored) {
						// Recording must never interfere with class loading.
					}
				}
				return transformed;
			}
		}
		return super.transform(input, className, stopBefore, recomputationContext);
	}

	private boolean isPureAtOrMixinOnly(String className) {
		try {
			Type type = Type.getObjectType(className.replace('.', '/'));
			List<ClassProcessor> matched = this.processors.transformersFor(type, false, null);
			if (matched.isEmpty()) {
				return false;
			}
			boolean sawSupported = false;
			for (int i = 0; i < matched.size(); i++) {
				ClassProcessor processor = unwrap(matched.get(i));
				if (this.processors.isMarker(processor)) {
					continue;
				}
				Class<?> cls = processor.getClass();
				if (cls != AccessTransformerService.class && cls != FMLMixinClassProcessor.class) {
					return false;
				}
				sawSupported = true;
			}
			return sawSupported;
		} catch (Throwable ignored) {
			return false;
		}
	}

	private static ClassProcessor unwrap(ClassProcessor processor) {
		ClassProcessor current = processor;
		while (current instanceof FixedNameClassProcessor wrapped) {
			current = wrapped.delegate();
		}
		return current;
	}
}
