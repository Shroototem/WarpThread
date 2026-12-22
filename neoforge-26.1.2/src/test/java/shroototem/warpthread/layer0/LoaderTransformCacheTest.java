package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import net.neoforged.accesstransformer.AccessTransformerList;
import net.neoforged.neoforgespi.transformation.ClassProcessor;
import net.neoforged.neoforgespi.transformation.ProcessorName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;

class LoaderTransformCacheTest {
	private static final String RULES = """
		public a.b.C
		public-f a.b.C field
		public a.b.C method(I)V
		public a.b.C *
		public a.b.C *()
		public a.b.C$Inner
		protected a.b.D other
		public x.Y <init>()V
		""";

	private static AccessTransformerList stock() throws IOException {
		AccessTransformerList list = new AccessTransformerList();
		list.loadAT(new StringReader(RULES), "test.cfg");
		return list;
	}

	@Test
	void indexGivesTheSameAnswersAsTheLoader() throws IOException {
		AccessTransformerList stock = stock();
		IndexedAccessTransformerList indexed = new IndexedAccessTransformerList(stock);

		assertEquals(stock.getTargets(), indexed.getTargets());
		assertSame(indexed.getTargets(), indexed.getTargets());
		for (String name : List.of("a/b/C", "a/b/C$Inner", "a/b/D", "x/Y", "not/There")) {
			Type type = Type.getObjectType(name);
			assertEquals(stock.getTransformersForTarget(type), indexed.getTransformersForTarget(type), name);
			assertEquals(stock.containsClassTarget(type), indexed.containsClassTarget(type), name);
			assertEquals(stock.getTargets().contains(type), indexed.getTargets().contains(type), name);
		}
		assertTrue(LoaderTransformCache.matches(stock, indexed));
	}

	@Test
	void rulesLoadedLaterAreSeen() throws IOException {
		AccessTransformerList stock = stock();
		IndexedAccessTransformerList indexed = new IndexedAccessTransformerList(stock);
		Type late = Type.getObjectType("late/Arrival");
		assertFalse(indexed.getTargets().contains(late));

		indexed.loadAT(new StringReader("public late.Arrival field"), "late.cfg");

		assertTrue(indexed.getTargets().contains(late));
		assertEquals(stock.getTransformersForTarget(late), indexed.getTransformersForTarget(late));
	}

	@Test
	void callersCannotCorruptTheIndex() throws IOException {
		IndexedAccessTransformerList indexed = new IndexedAccessTransformerList(stock());
		Type type = Type.getObjectType("a/b/C");
		indexed.getTransformersForTarget(type).clear();
		assertFalse(indexed.getTransformersForTarget(type).isEmpty());
	}

	@Test
	void onlyProcessorsThatRebuildTheirNameAreWrapped() {
		ProcessorName fixed = new ProcessorName("test", "fixed");
		ClassProcessor steady = new Named() {
			@Override
			public ProcessorName name() {
				return fixed;
			}
		};
		ClassProcessor rebuilding = new Named() {
			@Override
			public ProcessorName name() {
				return new ProcessorName("test", "rebuilt");
			}
		};

		List<ClassProcessor> result = LoaderTransformCache.withFixedNames(List.of(steady, rebuilding));

		assertSame(steady, result.get(0));
		assertNotSame(rebuilding, result.get(1));
		assertEquals(rebuilding.name(), result.get(1).name());
		assertSame(result.get(1).name(), result.get(1).name());
		assertEquals(rebuilding.runsAfter(), result.get(1).runsAfter());
		assertEquals(rebuilding.orderingHint(), result.get(1).orderingHint());
		assertTrue(result.get(1).handlesClass(new ClassProcessor.SelectionContext(Type.getObjectType("a/B"), false)));
		assertFalse(result.get(1).handlesClass(new ClassProcessor.SelectionContext(Type.getObjectType("a/B"), true)));
	}

	private abstract static class Named implements ClassProcessor {
		@Override
		public boolean handlesClass(SelectionContext context) {
			return !context.empty();
		}

		@Override
		public ComputeFlags processClass(TransformationContext context) {
			return ComputeFlags.NO_REWRITE;
		}
	}
}
