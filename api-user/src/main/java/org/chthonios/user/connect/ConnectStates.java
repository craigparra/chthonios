package org.chthonios.user.connect;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Connect flows in progress. A state names the person who started the flow and the browser it started in: it holds
 * the realm, subject, anchor, instance, nonce and PKCE verifier, and a SHA-256 of the browser's binding cookie. The
 * state itself and the cookie are stored only as digests.
 *
 * <p>A state is single use: the first {@link #take} of it deletes it, whether or not that take matches, so a state
 * presented from the wrong browser, for the wrong realm or instance or after it expired is spent.</p>
 */
@Component
public class ConnectStates {
    /** How long a person has to finish a connect. */
    public static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String OPAQUE = "[A-Za-z0-9_-]{43}";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    /** Creates the store of account connections in progress. */
    public ConnectStates(@Qualifier("userJdbcTemplate") JdbcTemplate jdbc, @Qualifier("userClock") Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** What the flow hands to the provider. Each value carries 256 random bits. */
    public record Issued(String state, String nonce, String verifier) {
        @Override public String toString() { return "Issued"; }
    }

    /** The flow as it was started. */
    public record Pending(String realm, String subject, String anchor, String instance, String nonce,
                          String verifier) {
        @Override public String toString() { return "Pending[realm=" + realm + ", instance=" + instance + "]"; }
    }

    /** Starts a connection for a person, bound to their browser. It also removes expired ones. */
    public Issued issue(String realm, String subject, String anchor, String instance, String browserBinding) {
        for (String value : new String[]{realm, subject, anchor, instance, browserBinding}) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing connect value");
        }
        var now = clock.instant();
        jdbc.update("delete from user_connect_states where expires_at <= ?", Timestamp.from(now));
        var issued = new Issued(random(), random(), random());
        jdbc.update("""
                insert into user_connect_states
                    (state_digest, realm, subject, anchor, instance, nonce, verifier, binding_digest, expires_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, digest(issued.state()), realm, subject, anchor, instance, issued.nonce(), issued.verifier(),
                digest(browserBinding), Timestamp.from(now.plus(LIFETIME)));
        return issued;
    }

    /**
     * Spends the state and returns the flow only if it has not expired, was started for {@code realm} and
     * {@code instance}, and the browser presents the binding cookie it was started with. Of concurrent takes, at most
     * one gets the flow.
     */
    public Optional<Pending> take(String state, String realm, String instance, String browserBinding) {
        if (state == null || !state.matches(OPAQUE)) return Optional.empty();
        String key = digest(state);
        var rows = jdbc.query("""
                select realm, subject, anchor, instance, nonce, verifier, binding_digest, expires_at
                from user_connect_states where state_digest = ?
                """, (rs, row) -> new Row(new Pending(rs.getString("realm"), rs.getString("subject"),
                        rs.getString("anchor"), rs.getString("instance"), rs.getString("nonce"),
                        rs.getString("verifier")), rs.getString("binding_digest"),
                        rs.getTimestamp("expires_at").toInstant()), key);
        if (rows.isEmpty()) return Optional.empty();
        // Only the taker whose delete removed the row may use it.
        if (jdbc.update("delete from user_connect_states where state_digest = ?", key) != 1) return Optional.empty();
        var row = rows.getFirst();
        boolean bound = browserBinding != null && MessageDigest.isEqual(HexFormat.of().parseHex(row.binding()),
                HexFormat.of().parseHex(digest(browserBinding)));
        boolean live = clock.instant().isBefore(row.expires());
        return bound && live && row.pending().realm().equals(realm) && row.pending().instance().equals(instance)
                ? Optional.of(row.pending())
                : Optional.empty();
    }

    private record Row(Pending pending, String binding, Instant expires) {}

    /** Returns a random 256-bit value for use in a URL. */
    static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Returns the SHA-256 digest of a value in hexadecimal. */
    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
