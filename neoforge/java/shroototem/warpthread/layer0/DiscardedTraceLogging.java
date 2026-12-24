package shroototem.warpthread.layer0;

import net.neoforged.fml.ModContainer;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.AppenderRef;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.core.filter.CompositeFilter;
import org.apache.logging.log4j.message.Message;

/**
 * FML traces every mod event before and after it reaches every mod, once per priority. With the default log
 * config those messages are built in full and then dropped, because no log file or console accepts TRACE.
 * That is hundreds of thousands of strings in a large modpack. This turns the messages away before they are
 * built, but only when nothing would have written them.
 *
 * <p>Changing the logger's level is not enough: FML's config accepts everything marked LOADING whatever its
 * level, so this has to be a filter that is asked first.
 */
final class DiscardedTraceLogging {
	private DiscardedTraceLogging() {
	}

	/** @return whether the messages were being dropped and are now skipped */
	static boolean silence() {
		return LogManager.getContext(ModContainer.class.getClassLoader(), false) instanceof LoggerContext context
			&& silence(context.getConfiguration(), ModContainer.class.getName());
	}

	static boolean silence(Configuration configuration, String loggerName) {
		if (writesTrace(configuration.getLoggerConfig(loggerName))) {
			return false;
		}
		Filter first = new TraceFilter(loggerName);
		Filter existing = configuration.getFilter();
		if (existing != null) {
			configuration.removeFilter(existing);
			configuration.addFilter(CompositeFilter.createFilters(new Filter[]{first, existing}));
		} else {
			configuration.addFilter(first);
		}
		return true;
	}

	/** Whether any appender that receives this logger's messages accepts TRACE. */
	static boolean writesTrace(LoggerConfig config) {
		for (LoggerConfig current = config; current != null; current = current.isAdditive() ? current.getParent() : null) {
			if (current.getAppenderRefs().size() != current.getAppenders().size()) {
				return true;
			}
			for (AppenderRef ref : current.getAppenderRefs()) {
				if (ref.getLevel() == null || ref.getLevel().isLessSpecificThan(Level.TRACE)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Turns away TRACE messages of one logger and leaves every other message to the filters after it. */
	private static final class TraceFilter extends AbstractFilter {
		private final String loggerName;

		TraceFilter(String loggerName) {
			this.loggerName = loggerName;
		}

		private Result decide(Logger logger, Level level) {
			return level == Level.TRACE && logger.getName().equals(this.loggerName) ? Result.DENY : Result.NEUTRAL;
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, String msg, Object... params) {
			return decide(logger, level);
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, Object msg, Throwable t) {
			return decide(logger, level);
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, Message msg, Throwable t) {
			return decide(logger, level);
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, String msg, Object p0) {
			return decide(logger, level);
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, String msg, Object p0, Object p1) {
			return decide(logger, level);
		}

		@Override
		public Result filter(Logger logger, Level level, Marker marker, String msg, Object p0, Object p1, Object p2) {
			return decide(logger, level);
		}
	}
}
