package shroototem.warpthread.layer5;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.transformer.Config;
import shroototem.warpthread.layer0.ModpackFingerprint;

public final class MixinConfigHasher {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");

	public record MixinConfigSnapshot(
		String name,
		String sourceId,
		String mixinPackage,
		int priority,
		boolean required,
		String pluginClassName,
		List<String> targets
	) {
	}

	public record MixinAnalysis(
		ModpackFingerprint combinedFingerprint,
		Set<String> excludedTargets,
		Set<String> allTransformableTargets,
		Set<String> mixinPackages,
		Set<String> pluginPackages,
		int configCount,
		boolean fastPathSafe
	) {
	}

	private MixinConfigHasher() {
	}

	public static List<IMixinConfig> collectActiveConfigs() {
		Map<String, IMixinConfig> byName = new LinkedHashMap<>();
		try {
			Object transformer = unwrapTransformer(MixinEnvironment.getCurrentEnvironment().getActiveTransformer());
			if (transformer != null) {
				try {
					Field processorField = findField(transformer.getClass(), "processor");
					if (processorField != null) {
						processorField.setAccessible(true);
						Object processor = processorField.get(transformer);
						if (processor != null) {
							collectProcessorList(processor, "configs", byName);
							collectProcessorList(processor, "pendingConfigs", byName);
						}
					}
				} catch (NoClassDefFoundError ignored) {
					// Mixin runtime absent (e.g., unit tests).
				} catch (Throwable t) {
					LOGGER.warn("[WarpThread] Failed reading active MixinProcessor configs: {}", t.getMessage());
				}
			}

			Set<Config> queuedConfigs = Mixins.getConfigs();
			if (queuedConfigs != null) {
				for (Config wrapper : queuedConfigs) {
					if (wrapper == null) {
						continue;
					}
					IMixinConfig cfg = wrapper.getConfig();
					addConfig(byName, cfg);
				}
			}
		} catch (NoClassDefFoundError ignored) {
			// Mixin runtime absent (e.g., unit tests).
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Failed collecting Mixin configs: {}", t.getMessage());
		}
		return new ArrayList<>(byName.values());
	}

	private static void collectProcessorList(Object processor, String fieldName, Map<String, IMixinConfig> byName)
		throws ReflectiveOperationException {
		Field listField = findField(processor.getClass(), fieldName);
		if (listField == null) {
			return;
		}
		listField.setAccessible(true);
		Object value = listField.get(processor);
		if (value instanceof Iterable<?> iterable) {
			for (Object item : iterable) {
				if (item instanceof IMixinConfig cfg) {
					addConfig(byName, cfg);
				} else if (item instanceof Config wrapper) {
					addConfig(byName, wrapper.getConfig());
				}
			}
		}
	}

	private static Field findField(Class<?> type, String name) {
		Class<?> current = type;
		while (current != null && current != Object.class) {
			try {
				return current.getDeclaredField(name);
			} catch (NoSuchFieldException ignored) {
				current = current.getSuperclass();
			}
		}
		return null;
	}

	private static void addConfig(Map<String, IMixinConfig> byName, IMixinConfig cfg) {
		if (cfg == null) {
			return;
		}
		String name = cfg.getName();
		String key = (name == null || name.isBlank()) ? ("<unnamed:" + System.identityHashCode(cfg) + ">") : name;
		byName.putIfAbsent(key, cfg);
	}

	private static String normalizePackagePrefix(String rawPkg) {
		if (rawPkg == null || rawPkg.isBlank()) {
			return "";
		}
		String dotForm = rawPkg.replace('/', '.');
		return dotForm.endsWith(".") ? dotForm : (dotForm + ".");
	}

	public static MixinAnalysis analyzeRuntime(ModpackFingerprint baseFingerprint) {
		List<MixinConfigSnapshot> snapshots = new ArrayList<>();
		Set<String> excludedTargets = new HashSet<>();
		Set<String> allTransformableTargets = new HashSet<>();
		Set<String> mixinPackages = new LinkedHashSet<>();
		Set<String> pluginPackages = new LinkedHashSet<>();
		boolean coprocessorsSafe = false;
		try {
			List<IMixinConfig> configs = collectActiveConfigs();
			for (IMixinConfig cfg : configs) {
				if (cfg == null) {
					continue;
				}
				Set<String> rawTargets = cfg.getTargets();
				List<String> sortedTargets = rawTargets == null ? List.of() : rawTargets.stream()
					.filter(t -> t != null && !t.isBlank())
					.map(t -> t.replace('/', '.'))
					.sorted()
					.toList();
				allTransformableTargets.addAll(sortedTargets);
				String mixinPkgPrefix = normalizePackagePrefix(cfg.getMixinPackage());
				if (!mixinPkgPrefix.isEmpty()) {
					mixinPackages.add(mixinPkgPrefix);
				}
				Object plugin = cfg.getPlugin();
				String pluginName = plugin == null ? "" : plugin.getClass().getName();
				if (plugin != null) {
					String pluginPkgPrefix = normalizePackagePrefix(plugin.getClass().getPackageName());
					if (!pluginPkgPrefix.isEmpty()) {
						pluginPackages.add(pluginPkgPrefix);
					}
					if (hasNonTrivialApplyHooks(plugin.getClass())) {
						excludedTargets.addAll(sortedTargets);
					}
				}
				snapshots.add(new MixinConfigSnapshot(
					safe(cfg.getName()),
					safe(cfg.getCleanSourceId()),
					safe(cfg.getMixinPackage()),
					cfg.getPriority(),
					cfg.isRequired(),
					pluginName,
					sortedTargets
				));
			}
			coprocessorsSafe = collectCoprocessorTargets(allTransformableTargets);
		} catch (NoClassDefFoundError ignored) {
			// Mixin runtime absent (e.g., unit tests).
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Failed analyzing Mixin configs: {}", t.getMessage());
		}
		boolean fastPathSafe = coprocessorsSafe && !snapshots.isEmpty();
		ModpackFingerprint combined = computeCombinedFingerprint(baseFingerprint, snapshots);
		return new MixinAnalysis(
			combined,
			Set.copyOf(excludedTargets),
			Set.copyOf(allTransformableTargets),
			Set.copyOf(mixinPackages),
			Set.copyOf(pluginPackages),
			snapshots.size(),
			fastPathSafe
		);
	}

	private static Object unwrapTransformer(Object transformer) {
		Object current = transformer;
		for (int depth = 0; depth < 4 && current != null; depth++) {
			String name = current.getClass().getName();
			if (!name.startsWith("shroototem.warpthread.")) {
				break;
			}
			Field delegateField = findField(current.getClass(), "delegate");
			if (delegateField == null) {
				break;
			}
			try {
				delegateField.setAccessible(true);
				Object next = delegateField.get(current);
				if (next == null || next == current) {
					break;
				}
				current = next;
			} catch (ReflectiveOperationException ignored) {
				break;
			}
		}
		return current;
	}

	private static boolean collectCoprocessorTargets(Set<String> allTransformableTargets) {
		try {
			Object transformer = unwrapTransformer(MixinEnvironment.getCurrentEnvironment().getActiveTransformer());
			if (transformer == null) {
				return false;
			}
			Field processorField = findField(transformer.getClass(), "processor");
			if (processorField == null) {
				return false;
			}
			processorField.setAccessible(true);
			Object processor = processorField.get(transformer);
			if (processor == null) {
				return false;
			}

			Field pendingField = findField(processor.getClass(), "pendingConfigs");
			if (pendingField == null) {
				return false;
			}
			pendingField.setAccessible(true);
			Object pendingObj = pendingField.get(processor);
			if (!(pendingObj instanceof java.util.Collection<?> pending) || !pending.isEmpty()) {
				return false;
			}

			Field coprocessorsField = findField(processor.getClass(), "coprocessors");
			if (coprocessorsField == null) {
				return false;
			}
			coprocessorsField.setAccessible(true);
			Object coprocessorsObj = coprocessorsField.get(processor);
			if (!(coprocessorsObj instanceof Iterable<?> coprocessors)) {
				return false;
			}

			boolean sawAccessor = false;
			boolean sawNestHost = false;
			for (Object coprocessor : coprocessors) {
				if (coprocessor == null) {
					continue;
				}
				String simpleName = coprocessor.getClass().getSimpleName();
				if ("MixinCoprocessorAccessor".equals(simpleName)) {
					if (!extractMapKeys(coprocessor, "accessorMixins", allTransformableTargets)) {
						return false;
					}
					sawAccessor = true;
				} else if ("MixinCoprocessorNestHost".equals(simpleName)) {
					if (!extractMapKeys(coprocessor, "nestHosts", allTransformableTargets)) {
						return false;
					}
					sawNestHost = true;
				}
			}
			return sawAccessor && sawNestHost;
		} catch (NoClassDefFoundError ignored) {
			return false;
		} catch (Throwable t) {
			LOGGER.warn("[WarpThread] Failed inspecting Mixin coprocessor targets; disabling fast path: {}", t.getMessage());
			return false;
		}
	}

	private static boolean extractMapKeys(Object target, String fieldName, Set<String> out)
		throws ReflectiveOperationException {
		Field mapField = findField(target.getClass(), fieldName);
		if (mapField == null) {
			return false;
		}
		mapField.setAccessible(true);
		Object mapObj = mapField.get(target);
		if (!(mapObj instanceof Map<?, ?> map)) {
			return false;
		}
		for (Object key : map.keySet()) {
			if (key instanceof String s && !s.isBlank()) {
				out.add(s.replace('/', '.'));
			}
		}
		return true;
	}

	public static ModpackFingerprint computeCombinedFingerprint(
		ModpackFingerprint baseFingerprint,
		List<MixinConfigSnapshot> configs
	) {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 unavailable", e);
		}
		ByteBuffer bb = ByteBuffer.allocate(16);
		bb.putLong(baseFingerprint.high());
		bb.putLong(baseFingerprint.low());
		digest.update(bb.array());
		updateStr(digest, "WARPTHREAD_MIXIN_CACHE_V2");

		List<MixinConfigSnapshot> sorted = new ArrayList<>(configs);
		sorted.sort(Comparator.comparing(MixinConfigSnapshot::name));
		updateInt(digest, sorted.size());
		for (MixinConfigSnapshot cfg : sorted) {
			updateStr(digest, cfg.name());
			updateStr(digest, cfg.sourceId());
			updateStr(digest, cfg.mixinPackage());
			updateInt(digest, cfg.priority());
			digest.update((byte) (cfg.required() ? 1 : 0));
			updateStr(digest, cfg.pluginClassName());
			updateInt(digest, cfg.targets().size());
			for (String target : cfg.targets()) {
				updateStr(digest, target);
			}
		}
		byte[] hash = digest.digest();
		ByteBuffer out = ByteBuffer.wrap(hash);
		return new ModpackFingerprint(out.getLong(), out.getLong());
	}

	private static boolean hasNonTrivialApplyHooks(Class<?> pluginClass) {
		String resource = pluginClass.getName().replace('.', '/') + ".class";
		ClassLoader cl = pluginClass.getClassLoader();
		if (cl == null) {
			return true;
		}
		try (InputStream in = cl.getResourceAsStream(resource)) {
			if (in == null) {
				return true;
			}
			ClassReader reader = new ClassReader(in);
			boolean[] nonTrivial = {false};
			reader.accept(new ClassVisitor(Opcodes.ASM9) {
				@Override
				public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
					if (!"preApply".equals(name) && !"postApply".equals(name)) {
						return null;
					}
					return new MethodVisitor(Opcodes.ASM9) {
						int opcodeCount = 0;

						private void count(int opcode) {
							this.opcodeCount++;
							if (this.opcodeCount > 1 || opcode != Opcodes.RETURN) {
								nonTrivial[0] = true;
							}
						}

						@Override
						public void visitInsn(int opcode) {
							count(opcode);
						}

						@Override
						public void visitIntInsn(int opcode, int operand) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitVarInsn(int opcode, int varIndex) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitTypeInsn(int opcode, String type) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle bsm, Object... args) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) {
							nonTrivial[0] = true;
						}

						@Override
						public void visitLdcInsn(Object value) {
							nonTrivial[0] = true;
						}
					};
				}
			}, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
			return nonTrivial[0];
		} catch (IOException | RuntimeException ignored) {
			return true;
		}
	}

	private static String safe(String s) {
		return s == null ? "" : s;
	}

	private static void updateStr(MessageDigest digest, String s) {
		byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
		updateInt(digest, bytes.length);
		digest.update(bytes);
		digest.update((byte) 0);
	}

	private static void updateInt(MessageDigest digest, int v) {
		digest.update((byte) (v >>> 24));
		digest.update((byte) (v >>> 16));
		digest.update((byte) (v >>> 8));
		digest.update((byte) v);
	}
}
