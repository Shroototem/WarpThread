package shroototem.warpthread.layer0;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.MarkerManager;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.xml.XmlConfiguration;
import org.junit.jupiter.api.Test;

class DiscardedTraceLoggingTest {
	private static final Marker LOADING = MarkerManager.getMarker("LOADING");

	/** The parts of FML's config that matter here, with a chosen level for the most detailed log. */
	private static LoggerContext context(String fileLevel) throws IOException {
		String xml = """
			<Configuration status="off">
				<filters>
					<MarkerFilter marker="LOADING" onMatch="ACCEPT" onMismatch="NEUTRAL"/>
				</filters>
				<Appenders>
					<CountingNoOp name="Console"/>
					<CountingNoOp name="File"/>
				</Appenders>
				<Loggers>
					<Root level="all">
						<AppenderRef ref="Console" level="info"/>
						<AppenderRef ref="File" %s/>
					</Root>
				</Loggers>
			</Configuration>
			""".formatted(fileLevel);
		LoggerContext context = new LoggerContext("test");
		context.start(new XmlConfiguration(context,
			new ConfigurationSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))));
		return context;
	}

	@Test
	void unwrittenTracesAreSkippedAndEverythingElseStays() throws IOException {
		try (LoggerContext context = context("level=\"debug\"")) {
			Logger target = context.getLogger("some.Target");
			Logger other = context.getLogger("some.Other");
			assertTrue(target.isEnabled(Level.TRACE, LOADING), "FML's marker filter lets these through");

			assertTrue(DiscardedTraceLogging.silence(context.getConfiguration(), "some.Target"));

			assertFalse(target.isEnabled(Level.TRACE, LOADING, "{} {}", 1, 2));
			assertFalse(target.isEnabled(Level.TRACE, LOADING, "{} {} {}", 1, 2, 3));
			assertFalse(target.isEnabled(Level.TRACE, null));
			for (Level level : List.of(Level.DEBUG, Level.INFO, Level.WARN, Level.ERROR)) {
				assertTrue(target.isEnabled(level, LOADING), level.name());
				assertTrue(target.isEnabled(level, null), level.name());
			}
			assertTrue(other.isEnabled(Level.TRACE, LOADING));
		}
	}

	@Test
	void tracesAreKeptWhenALogWantsThem() throws IOException {
		for (String level : List.of("level=\"trace\"", "level=\"all\"", "")) {
			try (LoggerContext context = context(level)) {
				assertFalse(DiscardedTraceLogging.silence(context.getConfiguration(), "some.Target"), level);
				assertTrue(context.getLogger("some.Target").isEnabled(Level.TRACE, LOADING), level);
			}
		}
	}
}
