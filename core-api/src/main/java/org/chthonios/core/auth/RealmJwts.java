package org.chthonios.core.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import org.chthonios.core.sdk.Iam;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** One trusted issuer's decoder and the last public keys IAM published for it. */
final class RealmJwts {

    private static final Duration FRESH = Duration.ofMinutes(1);
    private static final Duration DURING_OUTAGE = Duration.ofHours(1);
    private static final Duration RETRY = Duration.ofSeconds(5);
    private static final Set<JWSAlgorithm> ALGORITHMS = Stream.concat(JWSAlgorithm.Family.RSA.stream(),
            JWSAlgorithm.Family.EC.stream()).collect(Collectors.toUnmodifiableSet());

    private final String realm;
    private final Iam iam;
    private final Clock clock;
    private final NimbusJwtDecoder decoder;

    private record Snapshot(JWKSet keys, Instant fetched) {
        /** Returns whether a signing key is known. */
        boolean knows(String kid) {
            return keys.getKeyByKeyId(kid) != null;
        }
    }

    private volatile Snapshot snapshot = new Snapshot(new JWKSet(), null);
    private Instant earlyRefresh;
    private Instant failed;

    RealmJwts(Iam iam, String realm, String issuer, Clock clock) {
        this.iam = iam;
        this.realm = realm;
        this.clock = clock;
        var processor = new DefaultJWTProcessor<SecurityContext>();
        var selector = new JWSVerificationKeySelector<SecurityContext>(ALGORITHMS, this::select);
        processor.setJWSKeySelector((header, context) -> header.getKeyID() == null || header.getKeyID().isBlank()
                ? List.of() : selector.selectJWSKeys(header, context));
        // Use Spring's clock and allowance for all time checks.
        processor.setJWTClaimsSetVerifier((claims, context) -> { });
        var times = new JwtTimestampValidator(Duration.ofSeconds(5));
        times.setClock(clock);
        times.setAllowEmptyExpiryClaim(false);
        decoder = new NimbusJwtDecoder(processor);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(times, new JwtIssuerValidator(issuer)));
    }

    /** Returns the realm's name. */
    String realm() {
        return realm;
    }

    /** Decodes and verifies a token. */
    Jwt decode(String token) {
        return decoder.decode(token);
    }

    // Nimbus's matcher also accepts a key with no declared algorithm. IAM must specify it.
    private List<JWK> select(JWKSelector selector, SecurityContext context) throws KeySourceException {
        String kid = selector.getMatcher().getKeyIDs().iterator().next();
        // A slow lookup for a new key must not stall callers with a key we already have.
        Snapshot cached = snapshot;
        JWKSet keys = within(clock.instant(), cached.fetched(), FRESH) && cached.knows(kid)
                ? cached.keys() : current(kid);
        return selector.select(keys).stream().filter(key -> key.getAlgorithm() != null).toList();
    }

    private synchronized JWKSet current(String kid) throws KeySourceException {
        Instant now = clock.instant();
        boolean known = snapshot.knows(kid);
        boolean fresh = within(now, snapshot.fetched(), FRESH);
        if (fresh && known) {
            return snapshot.keys();
        }
        // Bound calls for invented key IDs, including when the previous call failed.
        if (!within(now, failed, RETRY) && (!fresh || !within(now, earlyRefresh, RETRY))) {
            if (fresh) {
                earlyRefresh = now;
            }
            try {
                Iam.Reply reply = iam.call(realm, "jwks", null, Map.of());
                if (reply.status() == 200 && reply.body() != null) {
                    snapshot = new Snapshot(JWKSet.parse(reply.body().toString()), now);
                    failed = null;
                    return snapshot.keys();
                }
            } catch (Exception e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
            // A slow timeout can itself take longer than the retry delay.
            failed = clock.instant();
        }
        if (failed != null && (!known || !within(clock.instant(), snapshot.fetched(), DURING_OUTAGE))) {
            throw new KeySourceException("IAM signing keys unavailable");
        }
        return snapshot.keys();
    }

    private static boolean within(Instant now, Instant since, Duration limit) {
        return since != null && !now.isBefore(since) && now.isBefore(since.plus(limit));
    }
}
