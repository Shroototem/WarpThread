package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BootHistoryTest {
	@TempDir
	Path tempDir;

	@Test
	void recordsColdBaselineAndWarmComparisonsAndBestTime() {
		Path historyFile = this.tempDir.resolve("boot_history.dat");

		BootHistory.RecordResult launch1 = BootHistory.recordAndSave(historyFile, 8000.0, 9500.0);
		assertEquals(1, launch1.launchCount());
		assertEquals(8000.0, launch1.coldBootMs(), 0.01);
		assertEquals(8000.0, launch1.bestBootMs(), 0.01);
		assertTrue(launch1.formatBanner().contains("Cold Baseline"));

		BootHistory.RecordResult launch2 = BootHistory.recordAndSave(historyFile, 4000.0, 5200.0);
		assertEquals(2, launch2.launchCount());
		assertEquals(8000.0, launch2.coldBootMs(), 0.01);
		assertEquals(8000.0, launch2.previousBootMs(), 0.01);
		assertEquals(4000.0, launch2.bestBootMs(), 0.01);
		String banner2 = launch2.formatBanner();
		assertTrue(banner2.contains("Launch #2"));
		assertTrue(banner2.contains("-4.00 s (-50.0%) [WarpThread]"));
		assertTrue(banner2.contains("-4.30 s (-45.3%) [JVM Wall]"));
		assertTrue(banner2.contains("Best: 4.00 s"));

		BootHistory.RecordResult launch3 = BootHistory.recordAndSave(historyFile, 4500.0, 5600.0);
		assertEquals(3, launch3.launchCount());
		assertEquals(4000.0, launch3.previousBootMs(), 0.01);
		assertEquals(4000.0, launch3.bestBootMs(), 0.01);
		String banner3 = launch3.formatBanner();
		assertTrue(banner3.contains("+0.50 s [WarpThread]"));
		assertTrue(banner3.contains("Best: 4.00 s"));
	}

	@Test
	void profilerFormatsDirectMillis() {
		StartupProfiler profiler = new StartupProfiler();
		profiler.recordDurationMillis(StartupPhase.JVM_PRE_BOOT, 1234.5);
		profiler.recordDurationMillis(StartupPhase.TOTAL_JVM_WALL, 5678.9);

		assertEquals(1234.5, profiler.getDurationMillis(StartupPhase.JVM_PRE_BOOT), 0.01);
		assertTrue(profiler.isCompleted(StartupPhase.JVM_PRE_BOOT));
		assertFalse(profiler.isCompleted(StartupPhase.PRE_LAUNCH));

		String summary = profiler.formatSummary("Launch #2 (Warm Cache)", "Layer X Stats: ok");
		assertTrue(summary.contains("Launch #2 (Warm Cache)"));
		assertTrue(summary.contains("JVM + Loader Pre-Boot"));
		assertTrue(summary.contains("1234.50 ms"));
		assertTrue(summary.contains("Total JVM Wall Time"));
		assertTrue(summary.contains("5678.90 ms"));
		assertTrue(summary.contains("Layer X Stats: ok"));
	}
}
