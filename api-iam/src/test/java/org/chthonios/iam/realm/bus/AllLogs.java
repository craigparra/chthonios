package org.chthonios.iam.realm.bus;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Collectors;

/** Keeps what every logger says, our own at every level, and keeps it out of the test output. */
class AllLogs implements AutoCloseable {

    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    private final Logger ours = (Logger) LoggerFactory.getLogger("org.chthonios");
    private final Level level = ours.getLevel();
    private final List<Appender<ILoggingEvent>> usual = new ArrayList<>();
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();

    AllLogs() {
        for (Iterator<Appender<ILoggingEvent>> all = root.iteratorForAppenders(); all.hasNext(); ) {
            usual.add(all.next());
        }
        events.start();
        root.addAppender(events);
        usual.forEach(root::detachAppender);
        ours.setLevel(Level.TRACE);
    }

    String text() {
        return List.copyOf(events.list).stream().map(event -> event.getLoggerName() + " " + event.getLevel() + " "
                + event.getFormattedMessage() + (event.getThrowableProxy() == null ? ""
                : ThrowableProxyUtil.asString(event.getThrowableProxy()))).collect(Collectors.joining("\n"));
    }

    @Override
    public void close() {
        ours.setLevel(level);
        usual.forEach(root::addAppender);
        root.detachAppender(events);
    }
}
