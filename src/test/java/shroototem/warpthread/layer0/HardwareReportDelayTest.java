package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class HardwareReportDelayTest {
	@Test
	void realReportsKeepTheirHardwarePart() {
		assertFalse(HardwareReportDelay.delay(() -> { }));
	}

	@Test
	void practiceReportGetsItAfterwardsOnAnotherThread() throws Exception {
		Assumptions.assumeTrue(Runtime.getRuntime().availableProcessors() >= 4);
		CompletableFuture<Thread> ranOn = new CompletableFuture<>();
		AtomicBoolean reportDone = new AtomicBoolean();
		AtomicBoolean afterReport = new AtomicBoolean();
		AtomicBoolean otherThreadDelayed = new AtomicBoolean(true);
		HardwareReportDelay.runPractice(() -> {
			assertTrue(HardwareReportDelay.delay(() -> {
				afterReport.set(reportDone.get());
				ranOn.complete(Thread.currentThread());
			}));
			// A real crash on another thread at the same moment must not be shortened.
			otherThreadDelayed.set(CompletableFuture.supplyAsync(() -> HardwareReportDelay.delay(() -> { })).join());
			reportDone.set(true);
		});
		assertNotSame(Thread.currentThread(), ranOn.get(10, TimeUnit.SECONDS));
		assertTrue(afterReport.get());
		assertFalse(otherThreadDelayed.get());
		assertFalse(HardwareReportDelay.delay(() -> { }));
	}

	@Test
	void aFailingPracticeReportFailsAsBefore() {
		assertThrows(IllegalStateException.class, () -> HardwareReportDelay.runPractice(() -> {
			throw new IllegalStateException();
		}));
		assertFalse(HardwareReportDelay.delay(() -> { }));
	}
}
