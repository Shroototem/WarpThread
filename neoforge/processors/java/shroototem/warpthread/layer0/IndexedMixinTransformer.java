package shroototem.warpthread.layer0;

import java.util.List;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

/** Forwards everything to Mixin, except that classes no mixin can touch are recognised without Mixin's help. */
final class IndexedMixinTransformer implements IMixinTransformer {
	private final IMixinTransformer delegate;
	private final MixinTargetIndexer indexer;

	IndexedMixinTransformer(IMixinTransformer delegate) throws ReflectiveOperationException {
		this.delegate = delegate;
		// Mixin guards its own state with this same lock.
		this.indexer = new MixinTargetIndexer(delegate, delegate);
	}

	/** Null while Mixin may still learn about new targets. */
	MixinTargetIndex index() {
		return this.indexer.index();
	}

	@Override
	public boolean couldTransformClass(MixinEnvironment environment, String name) {
		return !this.indexer.isUntouched(environment, name) && this.delegate.couldTransformClass(environment, name);
	}

	@Override
	public void audit(MixinEnvironment environment) {
		this.delegate.audit(environment);
	}

	@Override
	public List<String> reload(String mixinClass, ClassNode classNode) {
		return this.delegate.reload(mixinClass, classNode);
	}

	@Override
	public boolean computeFramesForClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.computeFramesForClass(environment, name, classNode);
	}

	@Override
	public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
		return this.delegate.transformClassBytes(name, transformedName, basicClass);
	}

	@Override
	public byte[] transformClass(MixinEnvironment environment, String name, byte[] classBytes) {
		return this.delegate.transformClass(environment, name, classBytes);
	}

	@Override
	public boolean transformClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.transformClass(environment, name, classNode);
	}

	@Override
	public byte[] generateClass(MixinEnvironment environment, String name) {
		return this.delegate.generateClass(environment, name);
	}

	@Override
	public boolean generateClass(MixinEnvironment environment, String name, ClassNode classNode) {
		return this.delegate.generateClass(environment, name, classNode);
	}

	@Override
	public IExtensionRegistry getExtensions() {
		return this.delegate.getExtensions();
	}
}
