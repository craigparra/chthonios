package org.chthonios.iam.realm.browser;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * One state per pending tab. The browser correlation cookie alone cannot redeem a request.
 *
 * @since 1.0.0
 */
@Component
public final class AttemptStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration LIFETIME = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final BrowserSecrets secrets;
    private final TransactionTemplate transaction;

    /**
     * @param jdbc the IAM database
     * @param clock the time source shared with browser sessions
     * @param secrets encryption for the saved request
     */
    public AttemptStore(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, @Qualifier("iamBrowserClock") Clock clock,
                        BrowserSecrets secrets) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.secrets = secrets;
        transaction = new TransactionTemplate(new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
    }

    /**
     * @param attempt the request to bind to its own state
     * @return the state to send to the browser
     */
    public String save(Attempt attempt) {
        cleanup();
        String state = BrowserSecrets.random();
        String digest = BrowserSecrets.digest(state);
        Instant now = Instant.ofEpochMilli(clock.millis());
        Attempt stored = new Attempt(attempt.realm(), attempt.client(), attempt.target(), attempt.issuer(),
                attempt.nonce(), attempt.verifier(), attempt.callback(), attempt.localPath(), attempt.bindingDigest(),
                now, now.plus(LIFETIME));
        String payload = secrets.encrypt(digest, JSON.writeValueAsBytes(stored));
        jdbc.update("""
                insert into browser_attempts(state_digest, realm, binding_digest, expires_at, payload)
                values (?, ?, ?, ?, ?)
                """, ps -> {
            ps.setString(1, digest);
            ps.setString(2, stored.realm());
            ps.setString(3, stored.bindingDigest());
            ps.setLong(4, stored.expiresAt().toEpochMilli());
            ps.setString(5, payload);
        });
        return state;
    }

    /**
     * @param state the callback state
     * @param browserBinding the correlation cookie for this tab
     * @return the live request exactly once, only to the initiating browser
     */
    public Optional<Attempt> consume(String state, String browserBinding) {
        if (state == null || state.isBlank() || browserBinding == null || browserBinding.isBlank()) {
            return Optional.empty();
        }
        String digest = BrowserSecrets.digest(state);
        String binding = BrowserSecrets.digest(browserBinding);
        return transaction.execute(status -> {
            var payload = jdbc.query("""
                    select payload from browser_attempts where state_digest = ? and binding_digest = ? for update
                    """, (rs, n) -> rs.getString(1), digest, binding).stream().findFirst();
            var attempt = payload.flatMap(value -> secrets.decrypt(digest, value))
                    .map(bytes -> JSON.readValue(bytes, Attempt.class))
                    .filter(a -> binding.equals(a.bindingDigest()) && clock.instant().isBefore(a.expiresAt()));
            if (attempt.isEmpty() || jdbc.update("delete from browser_attempts where state_digest = ?", digest) != 1) {
                return Optional.empty();
            }
            return attempt;
        });
    }

    /** @return how many expired requests were pruned */
    public int cleanup() {
        return jdbc.update("delete from browser_attempts where expires_at <= ?", clock.millis());
    }

    /**
     * @param realm the intended realm
     * @param client the client registration
     * @param target the requested application
     * @param issuer the expected issuer
     * @param nonce the expected nonce
     * @param verifier the PKCE verifier
     * @param callback the exact redirect URI
     * @param localPath the validated return path
     * @param bindingDigest digest of the initiating browser's correlation cookie
     * @param createdAt creation time assigned on save
     * @param expiresAt exclusive deadline assigned on save
     */
    public record Attempt(String realm, String client, String target, String issuer, String nonce, String verifier,
                          String callback, String localPath, String bindingDigest, Instant createdAt, Instant expiresAt) {

        /** Accepts the original browser binding and retains only its digest. */
        public Attempt(String realm, String client, String target, String issuer, String nonce, String verifier,
                       String callback, String localPath, String browserBinding) {
            this(realm, client, target, issuer, nonce, verifier, callback, localPath,
                    BrowserSecrets.digest(browserBinding), null, null);
            if (browserBinding.isBlank()) {
                throw new IllegalArgumentException("Missing browser binding");
            }
        }

        /** Keep callback data and secrets out of logs. */
        @Override
        public String toString() {
            return "Attempt[]";
        }
    }
}
