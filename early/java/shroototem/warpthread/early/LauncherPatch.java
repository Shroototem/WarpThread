package shroototem.warpthread.early;

import cpw.mods.modlauncher.Launcher;
import java.io.IOException;
import java.io.InputStream;
import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lets the launcher use {@link ModuleGraph} for the mods. The launcher's own two methods for this step are copied as
 * they are, with this one call changed, so everything else stays the way this version of the launcher does it.
 * If anything looks different than expected, the launcher is left alone.
 */
final class LauncherPatch {
	private static final Logger LOGGER = LoggerFactory.getLogger("warpthread");
	private static final String PACKAGE = "cpw/mods/modlauncher/";
	private static final String SERVICES = PACKAGE + "TransformationServicesHandler";
	private static final String LAYERS = PACKAGE + "ModuleLayerHandler";
	private static final String LAYERS_COPY = PACKAGE + "WarpThreadLayers";
	private static final String SERVICES_COPY = PACKAGE + "WarpThreadServices";
	private static final String BUILD_LOADER = "buildTransformingClassLoader";
	private static final String CONFIGURATION = Type.getInternalName(Configuration.class);
	private static final MethodType RESOLVE =
		MethodType.methodType(Configuration.class, ModuleFinder.class, List.class, ModuleFinder.class, Collection.class);

	private static final MethodType FAILED = MethodType.methodType(void.class, Throwable.class);

	private static Object original;
	static Throwable failure;

	private LauncherPatch() {
	}

	static void install() {
		if (!ModuleGraph.isNeeded() || original != null) {
			return;
		}
		try {
			ClassLoader loader = Launcher.class.getClassLoader();
			Class<?> services = Class.forName(SERVICES.replace('/', '.'), false, loader);
			Class<?> layers = Class.forName(LAYERS.replace('/', '.'), false, loader);
			Object current = ModuleGraph.get(Launcher.class, "transformationServicesHandler", Launcher.INSTANCE);
			if (current.getClass() != services) {
				return;
			}
			Object replacement = replacement(layers, current);
			original = current;
			ModuleGraph.set(Launcher.class, "transformationServicesHandler", Launcher.INSTANCE, replacement);
		} catch (Throwable e) {
			LOGGER.debug("[WarpThread] This launcher sorts its mods in its own way", e);
		}
	}

	/** The copy as a finished object with the same contents as the launcher's own one. */
	static Object replacement(Class<?> layers, Object current) throws Throwable {
		Class<?> services = current.getClass();
		ClassNode layersCode = read(layers);
		MethodHandles.Lookup own = MethodHandles.lookup();
		MethodHandles.Lookup layersCopy = define(layers, copyLayers(layersCode),
			Map.of("resolve", own.findStatic(LauncherPatch.class, "resolve", RESOLVE)));
		Method layer = only(Arrays.stream(layersCopy.lookupClass().getDeclaredMethods()).filter(method -> method.getName().equals("layer")).toList());
		MethodHandles.Lookup servicesCopy = define(services, copyServices(read(services), layersCode), Map.of(
			"layer", layersCopy.unreflect(layer),
			"failed", own.findStatic(LauncherPatch.class, "failed", FAILED)
		));
		Object replacement = ModuleGraph.allocate(servicesCopy.lookupClass());
		for (Field field : services.getDeclaredFields()) {
			if (!Modifier.isStatic(field.getModifiers())) {
				ModuleGraph.set(services, field.getName(), replacement, ModuleGraph.get(services, field.getName(), current));
			}
		}
		return replacement;
	}

	private static MethodHandles.Lookup define(Class<?> from, ClassNode copy, Map<String, MethodHandle> calls) throws ReflectiveOperationException {
		ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
		copy.accept(writer);
		return ModuleGraph.lookup().in(from)
			.defineHiddenClassWithClassData(writer.toByteArray(), calls, true, MethodHandles.Lookup.ClassOption.NESTMATE);
	}

	/** Called by the copy before the launcher's own code starts over. */
	private static void failed(Throwable reason) {
		failure = reason;
		LOGGER.warn("[WarpThread] Could not speed up how the mod files are put together", reason);
	}

	/** Called by the copy instead of {@link Configuration#resolveAndBind(ModuleFinder, List, ModuleFinder, Collection)}. */
	private static Configuration resolve(ModuleFinder before, List<Configuration> parents, ModuleFinder after, Collection<String> roots) {
		try {
			if (original == null) {
				throw new NoSuchFieldException("transformationServicesHandler");
			}
			// The copy has done its part once it gets here. Nobody else needs to see it.
			ModuleGraph.set(Launcher.class, "transformationServicesHandler", Launcher.INSTANCE, original);
		} catch (ReflectiveOperationException e) {
			LOGGER.debug("[WarpThread] Could not put the launcher's own part back", e);
		}
		long start = System.nanoTime();
		Configuration result = ModuleGraph.resolveAndBind(before, parents, after, roots);
		LOGGER.info("[WarpThread] Worked out which of the {} mod files see each other ({} ms).",
			result.modules().size(), (System.nanoTime() - start) / 1_000_000L);
		return result;
	}

	static ClassNode read(Class<?> type) throws IOException {
		try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
			if (in == null) {
				throw new IOException("No class file for " + type.getName());
			}
			ClassNode node = new ClassNode();
			new ClassReader(in.readAllBytes()).accept(node, 0);
			return node;
		}
	}

	/** The launcher's way to build a layer, which uses {@link #resolve} for this one step. */
	static ClassNode copyLayers(ClassNode layers) {
		MethodNode from = buildLayer(layers);
		ClassNode copy = new ClassNode();
		copy.visit(layers.version, Opcodes.ACC_FINAL | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC, LAYERS_COPY, null, "java/lang/Object", null);
		addBootstrap(copy);
		// The former "this" becomes the first parameter, which leaves all variables where they are.
		MethodNode to = new MethodNode(Opcodes.ACC_STATIC, "layer", staticDesc(from.desc), null, null);
		from.accept(to);
		for (AbstractInsnNode code : to.instructions.toArray()) {
			if (isResolveCall(code)) {
				to.instructions.set(code, new InvokeDynamicInsnNode("resolve", RESOLVE.toMethodDescriptorString(), bootstrap(LAYERS_COPY)));
			} else {
				useFromOutside(code, LAYERS);
			}
		}
		copy.methods.add(to);
		return copy;
	}

	/** A subclass that builds the mods' class loader like the launcher does, but with the layer from {@link #copyLayers}. */
	static ClassNode copyServices(ClassNode services, ClassNode layers) {
		MethodNode buildLayer = buildLayer(layers);
		MethodNode from = only(services.methods.stream().filter(method -> method.name.equals(BUILD_LOADER)).toList());
		ClassNode copy = new ClassNode();
		copy.visit(services.version, Opcodes.ACC_FINAL | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC, SERVICES_COPY, null, SERVICES, null);
		addBootstrap(copy);
		addOverride(copy, from);
		MethodNode to = new MethodNode(Opcodes.ACC_PRIVATE, "build", from.desc, null, null);
		from.accept(to);
		int layersBuilt = 0;
		for (AbstractInsnNode code : to.instructions.toArray()) {
			if (code instanceof MethodInsnNode call && call.owner.equals(LAYERS)
				&& call.name.equals(buildLayer.name) && call.desc.equals(buildLayer.desc)) {
				layersBuilt++;
				to.instructions.set(call, new InvokeDynamicInsnNode("layer", staticDesc(call.desc), bootstrap(SERVICES_COPY)));
			} else {
				useFromOutside(code, SERVICES);
			}
		}
		if (layersBuilt != 1) {
			throw new IllegalStateException("Unknown way to build the class loader");
		}
		copy.methods.add(to);
		return copy;
	}

	private static MethodNode buildLayer(ClassNode layers) {
		MethodNode method = only(layers.methods.stream()
			.filter(candidate -> !candidate.name.equals("<init>") && resolveCalls(candidate) > 0).toList());
		if (resolveCalls(method) != 1 || (method.access & Opcodes.ACC_STATIC) != 0) {
			throw new IllegalStateException("Unknown way to build a layer");
		}
		return method;
	}

	/** A copy may use private methods of the class it comes from, but not in the way that is reserved for the class itself. */
	private static void useFromOutside(AbstractInsnNode code, String owner) {
		if (code instanceof InvokeDynamicInsnNode dynamic) {
			for (int i = 0; i < dynamic.bsmArgs.length; i++) {
				if (dynamic.bsmArgs[i] instanceof Handle handle && handle.getOwner().equals(owner) && handle.getTag() == Opcodes.H_INVOKESPECIAL) {
					dynamic.bsmArgs[i] = new Handle(Opcodes.H_INVOKEVIRTUAL, owner, handle.getName(), handle.getDesc(), false);
				}
			}
		} else if (code instanceof MethodInsnNode call && call.owner.equals(owner) && call.getOpcode() == Opcodes.INVOKESPECIAL) {
			throw new IllegalStateException("Unknown call of " + call.name);
		}
	}

	/** The launcher calls this one. If the copy fails, the launcher's own code starts over. */
	private static void addOverride(ClassNode copy, MethodNode from) {
		MethodVisitor code = copy.visitMethod(from.access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL), from.name, from.desc, null, null);
		Label start = new Label();
		Label end = new Label();
		Label failed = new Label();
		code.visitCode();
		code.visitTryCatchBlock(start, end, failed, "java/lang/Throwable");
		code.visitLabel(start);
		call(code, from.desc, SERVICES_COPY, "build");
		code.visitLabel(end);
		code.visitInsn(Opcodes.ARETURN);
		code.visitLabel(failed);
		code.visitFrame(Opcodes.F_SAME1, 0, null, 1, new Object[] {"java/lang/Throwable"});
		code.visitInvokeDynamicInsn("failed", FAILED.toMethodDescriptorString(), bootstrap(SERVICES_COPY));
		call(code, from.desc, SERVICES, from.name);
		code.visitInsn(Opcodes.ARETURN);
		code.visitMaxs(0, 0);
		code.visitEnd();
	}

	private static void call(MethodVisitor code, String desc, String owner, String name) {
		code.visitVarInsn(Opcodes.ALOAD, 0);
		int slot = 1;
		for (Type type : Type.getArgumentTypes(desc)) {
			code.visitVarInsn(type.getOpcode(Opcodes.ILOAD), slot);
			slot += type.getSize();
		}
		code.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, name, desc, false);
	}

	/** Hands the methods of this class to the copy, which could not find them by name. */
	private static void addBootstrap(ClassNode copy) {
		MethodVisitor code = copy.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "bootstrap", bootstrapDesc(), null, null);
		String handle = Type.getInternalName(MethodHandle.class);
		String site = Type.getInternalName(ConstantCallSite.class);
		code.visitCode();
		code.visitTypeInsn(Opcodes.NEW, site);
		code.visitInsn(Opcodes.DUP);
		code.visitVarInsn(Opcodes.ALOAD, 0);
		code.visitLdcInsn("_");
		code.visitLdcInsn(Type.getObjectType("java/util/Map"));
		code.visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(MethodHandles.class), "classData",
			MethodType.methodType(Object.class, MethodHandles.Lookup.class, String.class, Class.class).toMethodDescriptorString(), false);
		code.visitTypeInsn(Opcodes.CHECKCAST, "java/util/Map");
		code.visitVarInsn(Opcodes.ALOAD, 1);
		code.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", true);
		code.visitTypeInsn(Opcodes.CHECKCAST, handle);
		code.visitMethodInsn(Opcodes.INVOKESPECIAL, site, "<init>", "(L" + handle + ";)V", false);
		code.visitInsn(Opcodes.ARETURN);
		code.visitMaxs(0, 0);
		code.visitEnd();
	}

	private static Handle bootstrap(String copy) {
		return new Handle(Opcodes.H_INVOKESTATIC, copy, "bootstrap", bootstrapDesc(), false);
	}

	private static String bootstrapDesc() {
		return MethodType.methodType(CallSite.class, MethodHandles.Lookup.class, String.class, MethodType.class).toMethodDescriptorString();
	}

	private static String staticDesc(String desc) {
		return "(L" + LAYERS + ";" + desc.substring(1);
	}

	private static int resolveCalls(MethodNode method) {
		int calls = 0;
		for (AbstractInsnNode code : method.instructions) {
			if (isResolveCall(code)) {
				calls++;
			}
		}
		return calls;
	}

	private static boolean isResolveCall(AbstractInsnNode code) {
		return code instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC && call.owner.equals(CONFIGURATION)
			&& call.name.equals("resolveAndBind") && call.desc.equals(RESOLVE.toMethodDescriptorString());
	}

	private static <T> T only(List<T> found) {
		if (found.size() != 1) {
			throw new IllegalStateException("Expected one, found " + found.size());
		}
		return found.get(0);
	}
}
