package org.chthonios.core.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.factories.DefaultJWSSignerFactory;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class TokenCheckerTest {

    private static final String BASE = "https://iam.example.test/iam";
    private static final String ISSUER = BASE + "/realms/default";
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant EXPIRES = NOW.plusSeconds(7200);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static RSAKey key;
    private static RSAKey next;

    @BeforeAll
    static void keys() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("one").algorithm(JWSAlgorithm.RS256).generate();
        next = new RSAKeyGenerator(2048).keyID("two").algorithm(JWSAlgorithm.RS256).generate();
    }

    private final TestClock clock = new TestClock();
    private final StubIam iam = new StubIam();
    private final TokenChecker tokens = checker("default");

    private TokenChecker checker(String... realms) {
        return new TokenChecker(iam, new TrustedRealms(BASE, List.of(realms)), "a", "id", "secret",
                Set.of("b"), clock, () -> TimeUnit.SECONDS.toNanos(clock.seconds));
    }

    @Test
    void checksTheEvidencePairIncludingOnCachedPersonalTokens() throws Exception {
        long deadline = NOW.plusSeconds(10).getEpochSecond();
        String token = signed(claims().claim("evidence_id", "version-a").claim("evidence_exp", deadline).build());
        assertEquals("version-a", tokens.check(token).evidenceId());
        assertEquals(deadline, tokens.check(token).evidenceExp());
        iam.active().put("evidence_id", "version-b").put("evidence_exp", deadline);
        assertEquals("version-b", tokens.check("pat-test").evidenceId());
        assertEquals(deadline * 1000, tokens.check("pat-test").expires());
        clock.seconds = 10;
        assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
        assertThrows(InvalidCredentialException.class, () -> tokens.check("pat-test"));
        assertThrows(InvalidCredentialException.class, () -> tokens.check(signed(claims()
                .claim("evidence_id", "version-a").build())));
    }

    @Test
    void refusesIdTokensEvenWhenTheClientIsNamedAfterTheAudience() throws Exception {
        String id = signed(claims().claim("token_use", "id").build());
        assertThrows(InvalidCredentialException.class, () -> tokens.check(id));
    }

    @Test
    void acceptsATokenOfATrustedRealm() throws Exception {
        String token = signed(claims().issuer(BASE + "/realms/partners").build());
        var checker = checker("default", "partners");
        var expected = new AuthenticationDetails("partners", "bob", List.of("a", "b"), List.of("read", "list"),
                null, List.of(), EXPIRES.toEpochMilli());
        assertEquals(expected, checker.check(token));
        var auth = checker.authenticate(new BearerTokenAuthenticationToken(token));
        assertTrue(auth.isAuthenticated());
        assertEquals(expected, auth.getPrincipal());
        assertNull(auth.getCredentials());
        assertEquals(List.of("partners"), iam.keysRequested);
        assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
        assertEquals(List.of("partners"), iam.keysRequested);
    }

    @Test
    void checksEachRealmsOwnAlgorithmAndAcceptsTokensWithoutScopes() throws Exception {
        var ec = new ECKeyGenerator(Curve.P_256).keyID("ec").algorithm(JWSAlgorithm.ES256).generate();
        var ps = new RSAKey.Builder(key).algorithm(JWSAlgorithm.PS256).build();
        for (JWK signingKey : List.of(ec, ps)) {
            iam.publicKey = signingKey.toPublicJWK();
            var algorithm = JWSAlgorithm.parse(signingKey.getAlgorithm().getName());
            var header = new JWSHeader.Builder(algorithm).keyID(signingKey.getKeyID()).build();
            var jwt = new SignedJWT(header, claims().claim("scope", null).build());
            jwt.sign(new DefaultJWSSignerFactory().createJWSSigner(signingKey, algorithm));
            assertTrue(checker("default").check(jwt.serialize()).scopes().isEmpty());
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokens")
    void refuses(String why, String token) {
        assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
    }

    static Stream<Arguments> invalidTokens() throws Exception {
        var claims = claims().build();
        var hs = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("one").build(), claims);
        hs.sign(new MACSigner(key.toRSAPublicKey().getEncoded()));
        return Stream.of(
                arguments("wrong signature", signed(next, "one", claims)),
                arguments("expired", signed(claims().expirationTime(Date.from(NOW.minusSeconds(6))).build())),
                arguments("future", signed(claims().notBeforeTime(Date.from(NOW.plusSeconds(6))).build())),
                arguments("no expiry", signed(claims().expirationTime(null).build())),
                arguments("no subject", signed(claims().subject(null).build())),
                arguments("none", new PlainJWT(claims).serialize()),
                arguments("HS256", hs.serialize()),
                arguments("untrusted", signed(claims().issuer(BASE + "/realms/other").build())),
                arguments("another host", signed(claims().issuer("https://elsewhere/iam/realms/default").build())),
                arguments("unknown kid", signed(key, "unknown", claims)),
                arguments("no kid", signed(key, null, claims)),
                arguments("malformed", "not-a-jwt"),
                arguments("blank", " "));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PS256", "HS256", ""})
    void requiresTheKeysOwnAlgorithm(String algorithm) throws Exception {
        iam.publicKey = new RSAKey.Builder(key.toPublicJWK())
                .algorithm(algorithm.isEmpty() ? null : JWSAlgorithm.parse(algorithm)).build();
        String token = signed(claims().build());
        assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
    }

    @Test
    void allowsFiveSecondsClockDifference() throws Exception {
        String future = signed(claims().notBeforeTime(Date.from(NOW.plusSeconds(5))).build());
        String expired = signed(claims().expirationTime(Date.from(NOW.minusSeconds(5))).build());
        assertEquals("bob", tokens.check(future).name());
        assertEquals("bob", tokens.check(expired).name());
    }

    @Test
    void aTokenForAnotherAudienceIsUnauthorisedNotInvalid() throws Exception {
        String jwt = signed(claims().audience("other").build());
        iam.active().put("aud", "other");
        for (String token : List.of(jwt, "pat-test")) {
            assertThrows(UnauthorisedAccessException.class, () -> tokens.check(token));
            assertThrows(AccessDeniedException.class,
                    () -> tokens.authenticate(new BearerTokenAuthenticationToken(token)));
        }
    }

    @Test
    void extraAudiencesAreRejectedEvenWithWarmKeysAndNeverCachedForPats() throws Exception {
        tokens.check(signed(claims().build()));
        String jwt = signed(claims().audience(List.of("a", "b", "other")).build());
        assertThrows(UnauthorisedAccessException.class, () -> tokens.check(jwt));
        iam.active().putArray("aud").add("a").add("b").add("other");
        assertThrows(UnauthorisedAccessException.class, () -> tokens.check("pat-test"));
        iam.active();
        assertEquals("bob", tokens.check("pat-test").name());
        assertEquals(2, iam.introspections.size());
    }

    @Test
    void noCompanionsAreAllowedByDefault() throws Exception {
        var strict = new TokenChecker(iam, new TrustedRealms(BASE, List.of("default")), "a", "id", "secret");
        String jwt = signed(claims().expirationTime(Date.from(Instant.now().plusSeconds(60))).build());
        assertThrows(UnauthorisedAccessException.class, () -> strict.check(jwt));
    }

    @Test
    void refusedPatsAreNeverCached() throws Exception {
        iam.active().put("aud", "other");
        assertThrows(UnauthorisedAccessException.class, () -> tokens.check("pat-test"));
        iam.active();
        assertEquals("bob", tokens.check("pat-test").name());
    }

    @Test
    void invalidBearerTokenErrorsOmitCredentials() {
        String credential = "malformed-credential";
        var error = assertThrows(InvalidBearerTokenException.class,
                () -> tokens.authenticate(new BearerTokenAuthenticationToken(credential)));
        assertFalse(error.getMessage().contains(credential));
        assertNull(error.getCause());
    }

    @Test
    void anOutageIsUnavailableAndNeverInvalid() throws Exception {
        iam.down = "default";
        for (String token : List.of(signed(claims().build()), "pat-test")) {
            assertThrows(ServiceUnavailableException.class, () -> tokens.check(token));
            var failure = assertThrows(AuthenticationServiceException.class,
                    () -> tokens.authenticate(new BearerTokenAuthenticationToken(token)));
            assertFalse(failure.getMessage().contains(token));
            assertNull(failure.getCause());
        }
    }

    @Test
    void checksJwtsWhileIamIsDownOnceItHasTheKeys() throws Exception {
        String token = signed(claims().build());
        tokens.check(token);
        iam.down = "default";
        clock.seconds = 60;
        assertEquals("bob", tokens.check(token).name());
        assertEquals(2, iam.keysRequested.size());
        String rotated = signed(next, "two", claims().build());
        assertThrows(ServiceUnavailableException.class, () -> tokens.check(rotated));
        clock.seconds = 3599;
        assertEquals("bob", tokens.check(token).name());
        clock.seconds = 3600;
        assertThrows(ServiceUnavailableException.class, () -> tokens.check(token));
    }

    @Test
    void theRetryDelayStartsWhenASlowKeyRefreshFails() throws Exception {
        String token = signed(claims().build());
        tokens.check(token);
        clock.seconds = 60;
        iam.down = "default";
        iam.keyLookup = new CountDownLatch(1);
        iam.releaseKeys = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var refresh = workers.submit(() -> tokens.check(token));
            try {
                assertTrue(iam.keyLookup.await(5, TimeUnit.SECONDS));
                clock.seconds += 6;
            } finally {
                iam.releaseKeys.countDown();
            }
            assertEquals("bob", refresh.get(5, TimeUnit.SECONDS).name());
        }
        assertEquals("bob", tokens.check(token).name());
        assertEquals(2, iam.keysRequested.size());
        clock.seconds += 5;
        assertEquals("bob", tokens.check(token).name());
        assertEquals(3, iam.keysRequested.size());
    }

    @Test
    void aSuccessfulRefreshForgetsDeletedKeys() throws Exception {
        String token = signed(claims().build());
        tokens.check(token);
        iam.publicKey = next.toPublicJWK();
        clock.seconds = 59;
        assertEquals("bob", tokens.check(token).name());
        clock.seconds = 60;
        assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
    }

    @Test
    void aKnownKeyDoesNotWaitForAnUnknownKeyLookup() throws Exception {
        String known = signed(claims().build());
        String unknown = signed(next, "two", claims().build());
        tokens.check(known);
        iam.keyLookup = new CountDownLatch(1);
        iam.releaseKeys = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var lookup = workers.submit(() ->
                    assertThrows(InvalidCredentialException.class, () -> tokens.check(unknown)));
            try {
                assertTrue(iam.keyLookup.await(5, TimeUnit.SECONDS));
                var local = workers.submit(() -> tokens.check(known));
                assertEquals("bob", local.get(2, TimeUnit.SECONDS).name());
            } finally {
                iam.releaseKeys.countDown();
            }
            lookup.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void aRotatedKeyIsFoundAndMadeUpKidsDoNotFloodIam() throws Exception {
        tokens.check(signed(claims().build()));
        iam.publicKey = next.toPublicJWK();
        assertEquals("bob", tokens.check(signed(next, "two", claims().build())).name());
        for (int i = 0; i < 1000; i++) {
            String token = signed(next, "unknown" + i, claims().build());
            assertThrows(InvalidCredentialException.class, () -> tokens.check(token));
        }
        assertEquals(2, iam.keysRequested.size());
        clock.seconds = 5;
        iam.publicKey = key.toPublicJWK();
        assertEquals("bob", tokens.check(signed(claims().build())).name());
        assertEquals(3, iam.keysRequested.size());
    }

    @Test
    void aPatIsCheckedOnceAMinuteAndKeepsItsGroupLimit() throws Exception {
        var active = iam.active();
        active.putArray("group_limit").add("DG-Developers");
        var bob = tokens.check("pat-test");
        assertEquals(List.of("DG-Developers"), bob.groupLimit());
        assertTrue(bob.roles().isEmpty());
        assertTrue(bob.has("read"));
        assertEquals(EXPIRES.toEpochMilli(), bob.expires());
        active.putArray("group_limit");
        clock.seconds = 59;
        assertEquals(bob, tokens.check("pat-test"));
        assertEquals(List.of("default"), iam.introspections);
        clock.seconds = 60;
        assertEquals(List.of(), tokens.check("pat-test").groupLimit());
        active.remove("group_limit");
        active.remove("scope");
        active.putArray("aud").add("a").add("b");
        var another = tokens.check("pat-different");
        assertNull(another.groupLimit());
        assertTrue(another.scopes().isEmpty());
        assertEquals(List.of("a", "b"), another.audience());
        assertEquals(3, iam.introspections.size());
    }

    @Test
    void aCachedPatNeverOutlivesItsExpiry() throws Exception {
        iam.active().put("exp", NOW.plusSeconds(10).getEpochSecond());
        tokens.check("pat-test");
        clock.seconds = 10;
        assertThrows(InvalidCredentialException.class, () -> tokens.check("pat-test"));
    }

    @Test
    void aPatIsTriedInEachTrustedRealm() throws Exception {
        var checker = checker("first", "default", "partners");
        assertThrows(InvalidCredentialException.class, () -> checker.check("pat-test"));
        iam.down = "first";
        assertThrows(ServiceUnavailableException.class, () -> checker.check("pat-test"));
        iam.active();
        assertEquals("bob", checker.check("pat-test").name());
        assertEquals(List.of("first", "default", "partners", "first", "default", "partners", "first", "default"),
                iam.introspections);
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "sub", "exp", "aud", "scope", "group_limit"})
    void malformedIntrospectionCannotGrantAccessOrBeCached(String field) throws Exception {
        iam.active().put(field, 1.5);
        assertThrows(ServiceUnavailableException.class, () -> tokens.check("pat-test"));
        iam.active();
        assertEquals("bob", tokens.check("pat-test").name());
    }

    @Test
    void refusesEmptyReservedOrDuplicateRealms() {
        for (var names : List.of(List.<String>of(), List.of(""), List.of("client"), List.of("system"),
                List.of("one", "one"))) {
            assertThrows(IllegalArgumentException.class, () -> new TrustedRealms(BASE, names));
        }
    }

    private static JWTClaimsSet.Builder claims() {
        return new JWTClaimsSet.Builder().issuer(ISSUER).subject("bob").audience(List.of("a", "b"))
                .claim("scope", "read list").expirationTime(Date.from(EXPIRES));
    }

    private static String signed(JWTClaimsSet claims) throws Exception {
        return signed(key, "one", claims);
    }

    private static String signed(RSAKey signer, String kid, JWTClaimsSet claims) throws Exception {
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).build(), claims);
        token.sign(new RSASSASigner(signer));
        return token.serialize();
    }

    private static class TestClock extends Clock {
        long seconds;

        @Override public Instant instant() { return NOW.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }

    private static class StubIam extends Iam {
        final List<String> keysRequested = new ArrayList<>();
        final List<String> introspections = new ArrayList<>();
        final Map<String, ObjectNode> replies = new HashMap<>();
        JWK publicKey = key.toPublicJWK();
        String down;
        CountDownLatch keyLookup = new CountDownLatch(0);
        CountDownLatch releaseKeys = new CountDownLatch(0);

        ObjectNode active() {
            var answer = JSON.createObjectNode().put("active", true).put("sub", "bob").put("aud", "a")
                    .put("scope", "read list").put("exp", EXPIRES.getEpochSecond());
            replies.put("default", answer);
            return answer;
        }

        @Override
        public Reply call(String realm, String operation, String authorization, Map<String, ?> parameters)
                throws IOException, InterruptedException {
            if ("jwks".equals(operation)) {
                keyLookup.countDown();
                releaseKeys.await();
                keysRequested.add(realm);
                assertNull(authorization);
                return realm.equals(down) ? new Reply(503, null)
                        : new Reply(200, JSON.readTree(new JWKSet(publicKey).toString()));
            }
            assertEquals("introspect", operation);
            assertTrue(Iam.basic("id", "secret").equals(authorization));
            assertTrue(parameters.get("token").toString().startsWith("pat-"));
            introspections.add(realm);
            if (realm.equals(down)) {
                throw new IOException("unavailable");
            }
            return new Reply(200, replies.getOrDefault(realm, JSON.createObjectNode().put("active", false)));
        }
    }
}
