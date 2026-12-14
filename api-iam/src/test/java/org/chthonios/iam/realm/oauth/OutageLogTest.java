package org.chthonios.iam.realm.oauth;

import ch.qos.logback.classic.Level;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.ConnectException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutageLogTest {

    private final AtomicLong nanos = new AtomicLong();
    private final OutageLog outages = new OutageLog(nanos::get);
    private final CapturedLog log = new CapturedLog(OutageLog.class);

    @AfterEach
    void stopCapturing() {
        log.close();
    }

    private static SourceUnavailableException outage(Throwable root) {
        return new SourceUnavailableException("The directory could not answer", new RuntimeException("between", root));
    }

    @Test
    void warnsOfTheRootCause() {
        outages.unavailable("default", outage(new ConnectException("Connection refused")));

        String warning = log.at(Level.WARN).getFirst();
        assertTrue(warning.contains("'default'"), warning);
        assertTrue(warning.contains("The directory could not answer"), warning);
        assertTrue(warning.contains("java.net.ConnectException: Connection refused"), warning);
        assertFalse(warning.contains("\n"), warning);
        String trace = String.join("\n", log.at(Level.DEBUG));
        assertTrue(trace.contains("at " + OutageLogTest.class.getName()), trace);
        assertTrue(trace.contains("Caused by: java.net.ConnectException: Connection refused"), trace);
    }

    @Test
    void anOutageWithNoCauseIsItsOwnCause() {
        outages.unavailable("default", new SourceUnavailableException("Switched off"));
        assertTrue(log.at(Level.WARN).getFirst().contains("Switched off"));
    }

    @Test
    void warnsOfTheSameCauseInTheSameRealmOnceAMinute() {
        for (int i = 0; i < 50; i++) {
            outages.unavailable("default", outage(new ConnectException("Connection refused " + i)));
        }
        assertEquals(1, log.at(Level.WARN).size());
        assertTrue(log.at(Level.DEBUG).stream().anyMatch(m -> m.contains("Connection refused 49")));

        outages.unavailable("partners", outage(new ConnectException("Connection refused")));
        outages.unavailable("default", outage(new SQLException("No such table")));
        assertEquals(3, log.at(Level.WARN).size());

        // Repeats do not put off the next warning, or a busy server would warn only once.
        nanos.addAndGet(Duration.ofSeconds(59).toNanos());
        outages.unavailable("default", outage(new ConnectException("Connection refused")));
        assertEquals(3, log.at(Level.WARN).size());
        nanos.addAndGet(Duration.ofSeconds(2).toNanos());
        outages.unavailable("default", outage(new ConnectException("Connection refused")));
        assertEquals(4, log.at(Level.WARN).size());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "No suitable driver found for jdbc:postgresql://db/iam?user=iam&password=hunter2&ssl=true",
            "Cannot open jdbc:h2:mem:iam;PASSWORD=hunter2;MODE=PostgreSQL",
            "Cannot reach ldaps://admin:hunter2@directory:636",
            "Cannot reach ldaps://admin:my hunter2 pass@directory:636",
            "Cannot reach ldaps://admin:my hunter2/p@ss word@directory:636",
            "Bad property {\"client_secret\": \"hunter2\"}",
            "Bad value for passphrase: hunter2",
            "Refused token pat-hunter2",
            "Refused eyJhbGciOi.hunter2.hunter2",
            "ERROR: null value in column \"kid\"\n  Detail: Failing row contains (hunter2, x)."})
    void neverLogsASecret(String message) {
        outages.unavailable("default", outage(new SQLException(message)));

        assertTrue(log.at(Level.WARN).getFirst().contains("java.sql.SQLException: "), log.all()::toString);
        assertFalse(log.all().toString().contains("hunter2"), log.all()::toString);
    }

    @Test
    void reportsAFaultWithItsStackTraceButNoSecret() {
        outages.failed("default", new IllegalStateException("Broken", new SQLException("password=hunter2")));

        String error = log.at(Level.ERROR).getFirst();
        assertTrue(error.contains("'default'"), error);
        assertTrue(error.contains("java.lang.IllegalStateException: Broken"), error);
        assertTrue(error.contains("at " + OutageLogTest.class.getName()), error);
        assertFalse(error.contains("hunter2"), error);
    }

    @Test
    void keepsWhatHelpsToFindTheFault() {
        outages.unavailable("default", outage(new SQLException(
                "FATAL: password authentication failed for user \"iam_blue\"")));
        assertTrue(log.at(Level.WARN).getFirst().contains("password authentication failed for user \"iam_blue\""));
    }

    @ParameterizedTest
    @ValueSource(strings = {"://", "secret", "secret ", "pat-", "a=b://c", "eyJ."})
    void aLongMessageTakesLittleTime(String repeated) {
        SourceUnavailableException outage = outage(new SQLException(repeated.repeat(500_000)));

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> outages.unavailable("default", outage));
        assertTrue(log.at(Level.WARN).getFirst().length() < 600);
    }

    /** What is cut off may be what shows that the text before it is a secret. */
    @ParameterizedTest
    @ValueSource(strings = {"ldaps://admin:hunter2 and more", "hunter2hunter2"})
    void aMessageCutInTheMiddleOfASecretShowsNoneOfIt(String secret) {
        for (int before = 3_900; before <= 4_100; before++) {
            OutageLog each = new OutageLog(nanos::get);
            each.unavailable("default", outage(new SQLException("Bad " + "1".repeat(before - 4) + " " + secret
                    + "0123456789abcdef".repeat(8) + "@directory")));
        }
        assertFalse(log.all().toString().contains("hunter2"), log.all()::toString);
    }

    @Test
    void aMessageCannotForgeALogLineOrFillTheLog() {
        outages.unavailable("default", outage(new SQLException("a\u0000b\u001b[31m" + "x".repeat(10_000))));
        String warning = log.at(Level.WARN).getFirst();
        assertTrue(warning.chars().noneMatch(Character::isISOControl));
        assertTrue(warning.length() < 600, () -> "length " + warning.length());
    }
}
