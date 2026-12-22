package shroototem.warpthread.layer0;

import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ProcessorName;

/**
 * Stands in for the last class processor to see which classes get loaded. The loader only asks the last one
 * when it really defines a class. When it merely reads a class for somebody it stops at an earlier one.
 */
final class RecordingClassProcessor extends FixedNameClassProcessor {
	private final ClassLoadRecorder recorder;

	RecordingClassProcessor(ClassProcessor delegate, ProcessorName name, ClassLoadRecorder recorder) {
		super(delegate, name);
		this.recorder = recorder;
	}

	@Override
	public boolean handlesClass(SelectionContext context) {
		if (!context.empty()) {
			this.recorder.onClassLoad(context.type());
		}
		return super.handlesClass(context);
	}
}
