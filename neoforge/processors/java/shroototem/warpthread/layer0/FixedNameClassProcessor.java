package shroototem.warpthread.layer0;

import java.util.Set;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ProcessorName;

/**
 * Forwards everything to another class processor but remembers its name. Some mods build a new
 * {@link ProcessorName} on every {@code name()} call, which runs two regex matches, and the loader asks
 * each processor for its name several times per loaded class.
 */
class FixedNameClassProcessor implements ClassProcessor {
	private final ClassProcessor delegate;
	private final ProcessorName name;

	FixedNameClassProcessor(ClassProcessor delegate, ProcessorName name) {
		this.delegate = delegate;
		this.name = name;
	}

	ClassProcessor delegate() {
		return this.delegate;
	}

	@Override
	public ProcessorName name() {
		return this.name;
	}

	@Override
	public Set<ProcessorName> runsBefore() {
		return this.delegate.runsBefore();
	}

	@Override
	public Set<ProcessorName> runsAfter() {
		return this.delegate.runsAfter();
	}

	@Override
	public Set<String> generatesPackages() {
		return this.delegate.generatesPackages();
	}

	@Override
	public OrderingHint orderingHint() {
		return this.delegate.orderingHint();
	}

	@Override
	public boolean handlesClass(SelectionContext context) {
		return this.delegate.handlesClass(context);
	}

	@Override
	public ComputeFlags processClass(TransformationContext context) {
		return this.delegate.processClass(context);
	}

	@Override
	public void afterProcessing(AfterProcessingContext context) {
		this.delegate.afterProcessing(context);
	}

	@Override
	public void link(LinkContext context) {
		this.delegate.link(context);
	}
}
