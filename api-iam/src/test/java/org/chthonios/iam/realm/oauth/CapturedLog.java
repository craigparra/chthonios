package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Keeps what one class logs, at every level, and keeps it out of the test output. */
public class CapturedLog implements AutoCloseable {

    private final Logger logger;
    private final Level level;
    private final boolean additive;
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();

    public CapturedLog(Class<?> source) {
        logger = (Logger) LoggerFactory.getLogger(source);
        level = logger.getLevel();
        additive = logger.isAdditive();
        logger.setLevel(Level.DEBUG);
        logger.setAdditive(false);
        events.start();
        logger.addAppender(events);
    }

    /** Keeps what the realms log when they answer 503 or 500. */
    public static CapturedLog ofFailures() {
        return new CapturedLog(OutageLog.class);
    }

    public List<String> all() {
        return List.copyOf(events.list).stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Includes any exceptions attached separately from formatted messages. */
    public List<String> withCauses() {
        return List.copyOf(events.list).stream().map(event -> event.getFormattedMessage()
                + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy()))).toList();
    }

    public List<String> at(Level wanted) {
        return List.copyOf(events.list).stream().filter(e -> e.getLevel().equals(wanted))
                .map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Override
    public void close() {
        logger.detachAppender(events);
        logger.setAdditive(additive);
        logger.setLevel(level);
    }
}
