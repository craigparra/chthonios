package org.chthonios.iam.realm.oauth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Says why a realm could not answer. Anyone can send requests during an outage, so the same kind of cause in the same
 * realm is a warning at most once a minute. Every outage, with its stack trace, is logged at debug level. A fault that
 * is not an outage is always an error.
 *
 * @since 1.0.0
 */
class OutageLog {

    private static final Logger LOG = LoggerFactory.getLogger(OutageLog.class);

    private static final Duration QUIET = Duration.ofMinutes(1);
    private static final int MAX_REMEMBERED = 1_000;
    private static final int MAX_CAUSES = 20;
    private static final int MAX_MESSAGE = 300;
    // The time some of the patterns take grows with the square of the length.
    private static final int MAX_READ = 4_000;

    private static final String HIDDEN = "***";
    private static final Pattern LINE_END = Pattern.compile("\\R");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}\\x{80}-\\x{9F}\\x{2028}\\x{2029}]");
    // A password may hold any character, so everything up to the last @ goes, and nothing after a password's name is
    // kept.
    private static final Pattern LOGIN_IN_URL = Pattern.compile("://.*@");
    private static final Pattern NAMED_SECRET = Pattern.compile("(?i)((?:passw(?:or)?d|pwd|passphrase|secret|token"
            + "|credentials?|authorization|salt|private_jwk)[\\w.-]*[\"']?\\s*[=:]).*");
    private static final Pattern TOKEN = Pattern.compile("\\b(?:eyJ|pat-)\\S+");
    private static final Pattern LONG_RUN = Pattern.compile("[A-Za-z0-9+/=_-]{40,}+");

    private final Cache<Key, Boolean> warned;

    /**
     * @param ticker the time source for the quiet minute
     */
    OutageLog(Ticker ticker) {
        warned = Caffeine.newBuilder().ticker(ticker).expireAfterWrite(QUIET).maximumSize(MAX_REMEMBERED)
                .executor(Runnable::run).build();
    }

    /**
     * @param realm  the realm's name
     * @param outage what stopped it from answering
     */
    void unavailable(String realm, SourceUnavailableException outage) {
        List<Throwable> causes = causes(outage);
        Throwable root = causes.getLast();
        if (warned.asMap().putIfAbsent(new Key(realm, root.getClass().getName()), true) == null) {
            LOG.warn("Answered 503 for realm '{}': {}. Cause: {}", realm, safe(outage.getMessage()), describe(root));
        }
        if (LOG.isDebugEnabled()) {
            LOG.debug("Answered 503 for realm '{}': {}", realm, trace(causes));
        }
    }

    /**
     * @param realm the realm's name
     * @param fault what went wrong that nothing expected
     */
    void failed(String realm, Throwable fault) {
        LOG.error("Answered 500 for realm '{}': {}", realm, trace(causes(fault)));
    }

    private static List<Throwable> causes(Throwable thrown) {
        return Stream.iterate(thrown, Objects::nonNull, Throwable::getCause).limit(MAX_CAUSES).toList();
    }

    // The logger would print every message in the chain as it is.
    private static String trace(List<Throwable> causes) {
        return causes.stream().map(cause -> describe(cause) + Stream.of(cause.getStackTrace())
                .map(frame -> "\n\tat " + frame).collect(Collectors.joining()))
                .collect(Collectors.joining("\nCaused by: "));
    }

    private static String describe(Throwable thrown) {
        return thrown.getClass().getName() + ": " + safe(thrown.getMessage());
    }

    /**
     * Drivers and directories write these messages, and some quote a connection URL or a value. PostgreSQL puts the
     * whole refused row on the second line.
     */
    private static String safe(String message) {
        if (message == null) {
            return "no message";
        }
        String line = LINE_END.split(message.strip(), 2)[0];
        String text = line.length() > MAX_READ ? line.substring(0, MAX_READ) : line;
        text = CONTROL.matcher(text).replaceAll(" ");
        text = LOGIN_IN_URL.matcher(text).replaceAll("://" + HIDDEN + "@");
        text = NAMED_SECRET.matcher(text).replaceAll("$1" + HIDDEN);
        text = TOKEN.matcher(text).replaceAll(HIDDEN);
        // Keys, hashes and digests have digits; the long words in a message, such as class names, rarely do.
        text = LONG_RUN.matcher(text).replaceAll(run ->
                run.group().chars().anyMatch(Character::isDigit) ? HIDDEN : run.group());
        if (text.length() > MAX_MESSAGE) {
            return text.substring(0, MAX_MESSAGE) + "...";
        }
        return line.length() > MAX_READ ? withoutItsEnd(text) : text;
    }

    /**
     * Drops the end of a text that was cut and then got short enough to show in full, because so much of it was hidden.
     * The cut may have taken what tells a pattern that the end is a secret, such as the {@code @} after a password.
     */
    private static String withoutItsEnd(String text) {
        String kept = text.substring(0, text.lastIndexOf(HIDDEN) + HIDDEN.length());
        int login = kept.indexOf("://", kept.lastIndexOf('@') + 1);
        return (login < 0 ? kept : kept.substring(0, login + 3) + HIDDEN) + "...";
    }

    private record Key(String realm, String cause) {
    }
}
