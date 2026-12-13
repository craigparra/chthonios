package org.chthonios.iam.realm.key;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.AsymmetricJWK;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.key.RealmKeyStore.StoredKey;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.Key;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Each realm's own signing keys, shared by every instance through the database and kept in memory for a minute.
 * A realm has one active key for its algorithm. A retired key no longer signs, but is published and accepted until
 * the last token it signed has expired.
 *
 * @since 1.0.0
 */
public class RealmKeys {

    private static final Logger LOG = LoggerFactory.getLogger(RealmKeys.class);

    private static final Duration CACHE_TIME = Duration.ofMinutes(1);
    private static final Duration UNKNOWN_KEY_INTERVAL = Duration.ofSeconds(5);
    private static final Duration CLOCK_DIFFERENCE = Duration.ofSeconds(5);
    // Longer than the cache time, because another instance may sign with a retired key until its cache expires.
    private static final Duration EXTRA_PUBLICATION = Duration.ofMinutes(5);
    private static final int RSA_BITS = 3072;
    private static final int ATTEMPTS = 3;

    private final RealmKeyStore store;
    private final Duration keepRetired;
    private final Clock clock;
    private final ConcurrentMap<CacheKey, CachedKeys> cache = new ConcurrentHashMap<>();

    /**
     * @param jdbc           the IAM database
     * @param passphrase     what private keys are encrypted with; the same for every instance
     * @param accessTokenTtl how long an access token lasts, and so how long it may need a retired key
     * @param clock          the time
     */
    public RealmKeys(JdbcTemplate jdbc, String passphrase, Duration accessTokenTtl, Clock clock) {
        this.store = new RealmKeyStore(jdbc, passphrase);
        this.keepRetired = accessTokenTtl.plus(EXTRA_PUBLICATION);
        this.clock = clock;
    }

    /**
     * The active key for the realm's algorithm, made if there is none. It holds the private part and its
     * {@code toString} shows it, so never log it.
     *
     * @param realm the realm
     * @return the key to sign with
     * @throws SourceUnavailableException when the database had to be asked and could not answer
     * @throws IllegalStateException      when the key was encrypted with another passphrase
     */
    public JWK signingKey(Realm realm) {
        return cached(realm).signingKey();
    }

    /**
     * The public parts of the active key and of the retired keys whose tokens may not have expired yet. It is
     * empty until the realm first signs something.
     *
     * @param realm the realm
     * @return the keys to publish
     * @throws SourceUnavailableException when the database had to be asked and could not answer
     */
    public JWKSet publicKeys(Realm realm) {
        return cached(realm).publicKeys();
    }

    /**
     * Retires the active key, signs with a new one from now on, and deletes keys no token can need any more. When
     * several instances rotate at once, one new key may serve them all.
     *
     * @param realm the realm
     * @throws SourceUnavailableException when the database could not be changed; the old key stays active
     * @throws IllegalStateException      when the active key was encrypted with another passphrase
     */
    public void rotate(Realm realm) {
        JWK key = generate(realm);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            Instant now = clock.instant();
            boolean replaced = store.replace(realm, key, now, now.minus(keepRetired));
            if (replaced || store.read(realm).stream().anyMatch(StoredKey::active)) {
                cached(realm).forget();
                LOG.info("Rotated the {} signing key of realm '{}'", realm.algorithm(), realm.name());
                return;
            }
        }
        throw noActiveKey(realm);
    }

    /**
     * Checks a token's signature, algorithm, issuer and expiry, but not its audience. Only the realm's own keys
     * count, whatever keys or key addresses the token carries.
     *
     * @param realm the realm
     * @return a decoder that throws {@link SourceUnavailableException}, and not a {@link JwtException}, when the
     * database had to be asked for a key and could not answer
     */
    public JwtDecoder decoder(Realm realm) {
        CachedKeys keys = cached(realm);
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector((header, context) -> verificationKeys(realm, keys, header));
        // Nimbus would check the times with its own clock and allowance; the validators below do it instead.
        processor.setJWTClaimsSetVerifier((claims, context) -> { });
        JwtTimestampValidator times = new JwtTimestampValidator(CLOCK_DIFFERENCE);
        times.setClock(clock);
        times.setAllowEmptyExpiryClaim(false);
        NimbusJwtDecoder decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(times, new JwtIssuerValidator(realm.issuer())));
        return token -> {
            try {
                return decoder.decode(token);
            } catch (JwtException e) {
                // Spring wraps whatever goes wrong while finding a key as a bad token.
                if (e.getCause() instanceof SourceUnavailableException unavailable) {
                    throw unavailable;
                }
                throw e;
            }
        };
    }

    private static List<Key> verificationKeys(Realm realm, CachedKeys keys, JWSHeader header)
            throws KeySourceException {
        if (header.getKeyID() == null || !realm.algorithm().equals(header.getAlgorithm().getName())) {
            return List.of();
        }
        Optional<JWK> key = keys.find(header.getKeyID());
        try {
            return key.isEmpty() ? List.of() : List.of(((AsymmetricJWK) key.get()).toPublicKey());
        } catch (JOSEException e) {
            throw new KeySourceException("The key '" + header.getKeyID() + "' cannot be used", e);
        }
    }

    private CachedKeys cached(Realm realm) {
        return cache.computeIfAbsent(new CacheKey(realm.name(), realm.algorithm()), key -> new CachedKeys(realm));
    }

    private List<StoredKey> readOrCreate(Realm realm) {
        List<StoredKey> stored = store.read(realm);
        JWK key = null;
        for (int attempt = 0; attempt < ATTEMPTS && stored.stream().noneMatch(StoredKey::active); attempt++) {
            if (key == null) {
                key = generate(realm);
            }
            if (store.insert(realm, key, clock.instant())) {
                LOG.info("Made the first {} signing key of realm '{}'", realm.algorithm(), realm.name());
            }
            // Whoever's key was stored, it is the one to use.
            stored = store.read(realm);
        }
        if (stored.stream().noneMatch(StoredKey::active)) {
            throw noActiveKey(realm);
        }
        return stored;
    }

    private static SourceUnavailableException noActiveKey(Realm realm) {
        return new SourceUnavailableException("No signing key could be stored for realm '" + realm.name() + "'");
    }

    private static JWK generate(Realm realm) {
        JWSAlgorithm algorithm = JWSAlgorithm.parse(realm.algorithm());
        String kid = UUID.randomUUID().toString();
        try {
            if (JWSAlgorithm.Family.EC.contains(algorithm)) {
                return new ECKeyGenerator(Curve.forJWSAlgorithm(algorithm).iterator().next())
                        .keyUse(KeyUse.SIGNATURE).algorithm(algorithm).keyID(kid).generate();
            }
            return new RSAKeyGenerator(RSA_BITS).keyUse(KeyUse.SIGNATURE).algorithm(algorithm).keyID(kid).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("No " + algorithm + " key could be made for realm '" + realm.name() + "'",
                    e);
        }
    }

    private static boolean within(Duration limit, Instant since, Instant now) {
        // A time in the future means the clock was set back, so nothing can be said about how long ago it was.
        return since != null && !now.isBefore(since) && now.isBefore(since.plus(limit));
    }

    // Changing a realm's algorithm changes its keys, so the two go together.
    private record CacheKey(String realm, String algorithm) {
    }

    /** What the database last said about one realm. */
    private final class CachedKeys {

        private final Realm realm;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Snapshot snapshot;
        // Counts finished reads, so a caller that waited for the lock knows whether a read ended meanwhile.
        private volatile int reads;
        // The two below are used only under the lock. The failure is the last read's, or null if it succeeded.
        private SourceUnavailableException failure;
        private Instant unknownKeyRead;

        private CachedKeys(Realm realm) {
            this.realm = realm;
        }

        private JWK signingKey() {
            Snapshot current = snapshot;
            if (!fresh(current) || current.active().isEmpty()) {
                current = refresh(true);
            }
            return current.signingKey();
        }

        private JWKSet publicKeys() {
            Snapshot current = snapshot;
            if (!fresh(current)) {
                current = refresh(false);
            }
            return new JWKSet(current.usable().map(StoredKey::publicKey).toList());
        }

        private Optional<JWK> find(String kid) {
            Snapshot current = snapshot;
            Optional<JWK> known = fresh(current) ? current.find(kid) : Optional.empty();
            return known.isPresent() ? known : findAgain(kid);
        }

        private void forget() {
            // Waiting for the lock means a read that began before the rotation cannot store its answer after this.
            lock.lock();
            try {
                snapshot = null;
            } finally {
                lock.unlock();
            }
        }

        private Snapshot refresh(boolean toSign) {
            int before = reads;
            lock.lock();
            try {
                Snapshot current = snapshot;
                if (fresh(current) && (!toSign || current.active().isPresent())) {
                    return current;
                }
                if (reads != before) {
                    throwFailure();
                }
                return read(toSign ? () -> readOrCreate(realm) : () -> store.read(realm));
            } finally {
                lock.unlock();
            }
        }

        // Anyone can send a token with a made-up key ID, so these reads are limited, failed ones included.
        private Optional<JWK> findAgain(String kid) {
            int before = reads;
            lock.lock();
            try {
                Snapshot current = snapshot;
                boolean fresh = fresh(current);
                Optional<JWK> known = fresh ? current.find(kid) : Optional.empty();
                if (known.isPresent()) {
                    return known;
                }
                boolean limited = within(UNKNOWN_KEY_INTERVAL, unknownKeyRead, clock.instant());
                if (limited || reads != before) {
                    throwFailure();
                }
                if (limited && fresh) {
                    return Optional.empty();
                }
                Instant started = clock.instant();
                try {
                    known = read(() -> store.read(realm)).find(kid);
                } finally {
                    if (known.isEmpty()) {
                        unknownKeyRead = started;
                    }
                }
                return known;
            } finally {
                lock.unlock();
            }
        }

        private Snapshot read(Supplier<List<StoredKey>> reader) {
            Instant started = clock.instant();
            failure = null;
            try {
                Snapshot current = new Snapshot(realm, started, reader.get());
                snapshot = current;
                return current;
            } catch (SourceUnavailableException e) {
                failure = e;
                throw e;
            } finally {
                reads++;
            }
        }

        private void throwFailure() {
            if (failure != null) {
                throw new SourceUnavailableException(failure.getMessage(), failure);
            }
        }

        private boolean fresh(Snapshot current) {
            return current != null && within(CACHE_TIME, current.read, clock.instant());
        }
    }

    /** One answer from the database. */
    private final class Snapshot {

        private final Realm realm;
        private final Instant read;
        private final List<StoredKey> keys;
        private volatile JWK signingKey;

        private Snapshot(Realm realm, Instant read, List<StoredKey> keys) {
            this.realm = realm;
            this.read = read;
            this.keys = keys;
        }

        private Optional<StoredKey> active() {
            return keys.stream().filter(StoredKey::active).findFirst();
        }

        // Decrypted only to sign, so an instance with the wrong passphrase can still check and publish.
        private JWK signingKey() {
            JWK key = signingKey;
            if (key == null) {
                key = store.decrypt(realm, active().orElseThrow());
                signingKey = key;
            }
            return key;
        }

        private Stream<StoredKey> usable() {
            Instant oldest = clock.instant().minus(keepRetired);
            return keys.stream().filter(key -> key.active() || !key.retired().isBefore(oldest));
        }

        private Optional<JWK> find(String kid) {
            return usable().filter(key -> key.kid().equals(kid)).map(StoredKey::publicKey).findFirst();
        }
    }
}
