package org.chthonios.iam.realm.key;

import ch.qos.logback.classic.Level;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.factories.DefaultJWSSignerFactory;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyType;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.zaxxer.hikari.HikariDataSource;
import org.chthonios.core.conf.Properties;
import org.chthonios.iam.realm.PasswordForToken;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.oauth.CapturedLog;
import org.chthonios.iam.realm.user.IamTestDatabase;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.chthonios.iam.realm.user.UserChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.transaction.support.TransactionTemplate;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Most tests use elliptic-curve realms, because an RSA key takes far longer to make. */
@Timeout(60)
class RealmKeysTest {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String PASSPHRASE = "keys-passphrase";
    // Only the test of the encryption itself pays for the real, slow derivation.
    private static final int FEW_ITERATIONS = 10;
    private static final Realm REALM = realm("default", "ES256");

    private HikariDataSource database;
    private JdbcTemplate jdbc;
    private HookedDataSource hooked;
    private HookedDataSource otherHooked;
    private TestClock clock;
    private RealmKeys keys;
    private RealmKeys other;

    @BeforeEach
    void startTwoInstancesOnOneDatabase() {
        database = IamTestDatabase.migrated();
        jdbc = new JdbcTemplate(database);
        clock = new TestClock();
        hooked = new HookedDataSource(database);
        otherHooked = new HookedDataSource(database);
        keys = instance(hooked, PASSPHRASE);
        other = instance(otherHooked, PASSPHRASE);
    }

    @AfterEach
    void close() {
        database.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"RS256", "PS384", "ES512"})
    void createsOneKeyOfTheRightTypeAndKeepsIt(String algorithm) throws Exception {
        Realm realm = realm("default", algorithm);

        JWK key = keys.signingKey(realm);

        if (algorithm.startsWith("ES")) {
            assertEquals(KeyType.EC, key.getKeyType());
            assertEquals(Curve.P_521, key.toECKey().getCurve());
        } else {
            assertEquals(KeyType.RSA, key.getKeyType());
            assertEquals(3072, key.size());
        }
        assertTrue(key.isPrivate());
        assertEquals(key, keys.signingKey(realm));
        assertEquals(key, other.signingKey(realm));
        assertEquals(1, rows());
        JWK published = keys.publicKeys(realm).getKeys().getFirst();
        assertEquals(key.toPublicJWK(), published);
        assertEquals(key.getKeyID(), published.getKeyID());
        assertEquals(KeyUse.SIGNATURE, published.getKeyUse());
        assertEquals(algorithm, published.getAlgorithm().getName());
        assertEquals("bob", other.decoder(realm).decode(token(realm, key)).getSubject());
        if (key.getKeyType().equals(KeyType.RSA)) {
            String sameKeyOtherAlgorithm = sign(header("RS512", key.getKeyID()).build(), key, claims(realm).build());
            assertThrows(BadJwtException.class, () -> keys.decoder(realm).decode(sameKeyOtherAlgorithm));
        }
    }

    @Test
    void twoInstancesStartingTogetherUseTheSameKey() throws Exception {
        // The first two connections find no key and the third inserts one, so both instances insert.
        CyclicBarrier bothFoundNone = new CyclicBarrier(2);
        HookedDataSource.Hook meetBeforeInserting = connection -> {
            if (connection == 3) {
                bothFoundNone.await(10, TimeUnit.SECONDS);
            }
        };
        hooked.hook(meetBeforeInserting);
        otherHooked.hook(meetBeforeInserting);

        List<JWK> made = together(() -> keys.signingKey(REALM), () -> other.signingKey(REALM));

        assertEquals(made.get(0), made.get(1));
        assertEquals(1, rows());
    }

    @Test
    void realmsHaveDifferentKeys() {
        Realm partners = realm("partners", "ES256");

        JWK first = keys.signingKey(REALM);
        JWK second = keys.signingKey(partners);

        assertNotEquals(first.toPublicJWK(), second.toPublicJWK());
        assertNotEquals(first.getKeyID(), second.getKeyID());
        assertFalse(first.getKeyID().contains("default"));
        assertEquals(Set.of(first.getKeyID()), published(keys, REALM));
        assertEquals(Set.of(second.getKeyID()), published(keys, partners));
    }

    @Test
    void neverPublishesOrStoresAReadablePrivateKey() {
        JWK key = keys.signingKey(REALM);

        JWKSet set = keys.publicKeys(REALM);

        assertFalse(set.toString(false).contains("\"d\""));
        Map<String, Object> row = jdbc.queryForMap("select * from realm_keys");
        String stored = (String) row.get("private_jwk");
        assertFalse(stored.contains("\"d\""));
        assertFalse(stored.contains(key.toECKey().getD().toString()));
        assertFalse(((String) row.get("public_jwk")).contains("\"d\""));
        keys.rotate(REALM);
        assertEquals(2, jdbc.queryForList("select distinct salt from realm_keys", String.class).size());
    }

    @Test
    void publishingMakesTheFirstKeyButCheckingATokenDoesNot() throws Exception {
        String unknown = token(REALM, strangersKey());
        assertThrows(BadJwtException.class, () -> keys.decoder(REALM).decode(unknown));
        assertEquals(0, rows());

        Set<String> published = published(keys, REALM);

        assertEquals(1, published.size());
        assertEquals(1, rows());
        assertEquals(published, published(other, REALM));
        assertEquals(published, Set.of(other.signingKey(REALM).getKeyID()));
    }

    @Test
    void aNewKeyIsPublishedAtOnceAndSignsTwoMinutesLater() {
        JWK old = keys.signingKey(REALM);
        clock.advance(Duration.ofSeconds(10));
        keys.rotate(REALM);

        assertEquals(old, keys.signingKey(REALM));
        assertEquals(2, published(keys, REALM).size());

        clock.advance(Duration.ofSeconds(119));
        assertEquals(old, keys.signingKey(REALM));
        clock.advance(Duration.ofSeconds(1));
        JWK current = keys.signingKey(REALM);
        assertNotEquals(old.getKeyID(), current.getKeyID());
        assertEquals(Set.of(old.getKeyID(), current.getKeyID()), published(keys, REALM));
    }

    @Test
    void aKeyBecomesDueWhileTheKeysAreCached() {
        JWK old = keys.signingKey(REALM);
        clock.advance(Duration.ofSeconds(1));
        keys.rotate(REALM);
        clock.advance(Duration.ofSeconds(90));
        assertEquals(old, keys.signingKey(REALM));
        hooked.down();

        clock.advance(Duration.ofSeconds(30));

        assertNotEquals(old.getKeyID(), keys.signingKey(REALM).getKeyID());
        assertEquals(0, hooked.connections());
    }

    @Test
    void twoRotationsThirtySecondsApartSignWithEachKeyInTurn() {
        JWK first = keys.signingKey(REALM);
        clock.advance(Duration.ofHours(1));
        keys.rotate(REALM);
        String second = activeKid();
        clock.advance(Duration.ofSeconds(30));
        keys.rotate(REALM);
        String third = activeKid();

        assertEquals(first.getKeyID(), keys.signingKey(REALM).getKeyID());
        clock.advance(Duration.ofSeconds(89));
        assertEquals(first.getKeyID(), keys.signingKey(REALM).getKeyID());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(second, keys.signingKey(REALM).getKeyID());
        clock.advance(Duration.ofSeconds(29));
        assertEquals(second, keys.signingKey(REALM).getKeyID());
        clock.advance(Duration.ofSeconds(1));
        assertEquals(third, keys.signingKey(REALM).getKeyID());
        assertEquals(Set.of(first.getKeyID(), second, third), published(keys, REALM));
    }

    @Test
    void noInstanceSignsWithAKeyAnotherHasNotPublished() {
        keys.signingKey(REALM);
        clock.advance(Duration.ofHours(1));
        for (int second = 0; second < 300; second += 10) {
            // Each refreshes its cache at a different time, and both rotate.
            if (second % 60 == 0) {
                keys.publicKeys(REALM);
            }
            if (second == 10 || second == 40) {
                other.rotate(REALM);
            }
            if (second == 50) {
                keys.rotate(REALM);
            }
            assertTrue(published(keys, REALM).contains(other.signingKey(REALM).getKeyID()), "at " + second);
            assertTrue(published(other, REALM).contains(keys.signingKey(REALM).getKeyID()), "at " + second);
            clock.advance(Duration.ofSeconds(10));
        }
        assertEquals(activeKid(), keys.signingKey(REALM).getKeyID());
    }

    @Test
    void aRotationByAnInstanceWhoseClockIsBehindStillReplacesTheKeyInTheEnd() {
        keys.signingKey(REALM);
        clock.advance(Duration.ofHours(1));
        keys.rotate(REALM);
        RealmKeys behind = new RealmKeys(new JdbcTemplate(database), PASSPHRASE, TTL,
                Clock.offset(clock, Duration.ofSeconds(-3)), FEW_ITERATIONS);

        behind.rotate(REALM);

        clock.advance(Duration.ofMinutes(3));
        assertEquals(activeKid(), keys.signingKey(REALM).getKeyID());
    }

    @Test
    void keepsTheOldPublicKeyAfterRotationUntilItsTokensExpire() throws Exception {
        JWK old = keys.signingKey(REALM);
        clock.advance(Duration.ofSeconds(1));
        keys.rotate(REALM);
        clock.advance(Duration.ofMinutes(2));
        JWK current = keys.signingKey(REALM);
        assertNotEquals(old.getKeyID(), current.getKeyID());

        clock.advance(TTL.plusMinutes(3));
        assertEquals(Set.of(old.getKeyID(), current.getKeyID()), published(keys, REALM));
        assertEquals("bob", keys.decoder(REALM).decode(token(REALM, old)).getSubject());

        clock.advance(Duration.ofSeconds(1));
        assertEquals(Set.of(current.getKeyID()), published(keys, REALM));
        assertThrows(BadJwtException.class, () -> keys.decoder(REALM).decode(token(REALM, old)));
        assertEquals(2, rows());

        keys.rotate(REALM);
        assertEquals(2, rows());
        assertEquals(0, jdbc.queryForObject("select count(*) from realm_keys where kid = ?", Integer.class,
                old.getKeyID()));
        assertEquals(current, keys.signingKey(REALM));
        assertEquals("bob", keys.decoder(REALM).decode(token(REALM, current)).getSubject());
    }

    @Test
    void acceptsATokenSignedByAnotherInstanceJustAfterItRotated() throws Exception {
        JWK old = keys.signingKey(REALM);
        JwtDecoder decoder = keys.decoder(REALM);
        decoder.decode(token(REALM, old));

        clock.advance(Duration.ofSeconds(1));
        other.rotate(REALM);
        // An instance whose clock is ahead signs with the new key while this one still caches the old list.
        JWK current = new RealmKeys(new JdbcTemplate(database), PASSPHRASE, TTL,
                Clock.offset(clock, Duration.ofMinutes(2)), FEW_ITERATIONS).signingKey(REALM);

        assertNotEquals(old.getKeyID(), current.getKeyID());
        assertEquals("bob", decoder.decode(token(REALM, current)).getSubject());
        assertEquals("bob", other.decoder(REALM).decode(token(REALM, old)).getSubject());
    }

    @Test
    void anInstanceLearnsWithinAMinuteOfARotationElsewhere() {
        JWK old = keys.signingKey(REALM);
        other.rotate(REALM);

        clock.advance(Duration.ofSeconds(59));
        assertEquals(Set.of(old.getKeyID()), published(keys, REALM));
        clock.advance(Duration.ofSeconds(1));
        assertEquals(published(other, REALM), published(keys, REALM));
        assertEquals(2, published(keys, REALM).size());
    }

    @Test
    void aPrivateKeyIsDecryptedOnceAndForgottenWhenItCanNoLongerBeUsed() {
        keys.signingKey(REALM);
        RealmKeys reader = instance(database, PASSPHRASE);
        JWK old = reader.signingKey(REALM);
        jdbc.update("update realm_keys set private_jwk = 'unreadable'");

        clock.advance(Duration.ofMinutes(1));
        assertEquals(old, reader.signingKey(REALM));

        reader.rotate(REALM);
        Duration unusable = TTL.plusMinutes(5).plusSeconds(1);
        clock.advance(unusable);
        assertNotEquals(old, reader.signingKey(REALM));
        // Only a clock set back makes the old key sign again, which shows whether it was still in memory.
        clock.advance(unusable.negated());
        assertThrows(IllegalStateException.class, () -> reader.signingKey(REALM));
    }

    @Test
    void privateKeysAreEncryptedWithAesGcmAndASlowDerivation() throws Exception {
        Realm rsa = realm("default", "RS256");
        JWK key = new RealmKeys(new JdbcTemplate(database), PASSPHRASE, TTL, clock).signingKey(rsa);

        Map<String, Object> row = jdbc.queryForMap("select private_jwk, salt from realm_keys");
        String stored = (String) row.get("private_jwk");
        byte[] value = Base64.getDecoder().decode(stored);
        byte[] salt = HexFormat.of().parseHex((String) row.get("salt"));
        assertEquals(16, salt.length);
        byte[] secret = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(PASSPHRASE.toCharArray(), salt, 600_000, 256)).getEncoded();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128, value, 0, 16));
        String json = new String(cipher.doFinal(value, 16, value.length - 16), StandardCharsets.UTF_8);
        assertEquals(key, JWK.parse(json));
        assertTrue(stored.length() < 16384 / 4, "the column holds 16384 characters, and this took " + stored.length());
    }

    @Test
    void theWrongPassphraseIsAnErrorAndMakesNoNewKey() throws Exception {
        JWK key = keys.signingKey(REALM);
        RealmKeys wrong = instance(database, "other");
        String expected = "Set chthonios.service.iam.keys.passphrase to the passphrase that encrypted the keys of "
                + "realm 'default'.";

        assertEquals(expected, assertThrows(IllegalStateException.class, () -> wrong.signingKey(REALM)).getMessage());
        assertEquals(expected, assertThrows(IllegalStateException.class, () -> wrong.rotate(REALM)).getMessage());

        assertEquals(1, rows());
        assertEquals(key, instance(database, PASSPHRASE).signingKey(REALM));
        assertEquals(Set.of(key.getKeyID()), published(wrong, REALM));
        assertEquals("bob", wrong.decoder(REALM).decode(token(REALM, key)).getSubject());
    }

    @Test
    void theWrongPassphraseMakesNoKeyWhenTheRealmHasOnlyKeysForAnotherAlgorithm() {
        Realm changed = realm("default", "ES384");
        JWK key = keys.signingKey(REALM);
        RealmKeys wrong = instance(database, "other");

        for (int i = 0; i < 2; i++) {
            assertThrows(IllegalStateException.class, () -> wrong.signingKey(changed));
            assertThrows(IllegalStateException.class, () -> wrong.publicKeys(changed));
            assertThrows(IllegalStateException.class, () -> wrong.rotate(changed));
        }
        assertEquals(1, rows());
        assertNotEquals(key, keys.signingKey(changed));
        assertEquals(2, rows());

        // Another realm's keys say nothing about this one.
        assertEquals("ES256", wrong.signingKey(realm("partners", "ES256")).getAlgorithm().getName());
    }

    @Test
    void theWrongPassphraseDoesNotRotateWhenAnotherKeyOfTheRealmCannotBeRead() {
        Realm changed = realm("default", "ES384");
        keys.signingKey(REALM);
        // As if the two had been made before this was checked.
        jdbc.update("update realm_keys set realm = 'away'");
        RealmKeys wrong = instance(database, "other");
        wrong.signingKey(changed);
        jdbc.update("update realm_keys set realm = 'default'");

        assertThrows(IllegalStateException.class, () -> wrong.rotate(changed));
        assertThrows(IllegalStateException.class, () -> keys.rotate(REALM));
        assertEquals(2, rows());
    }

    @Test
    void warnsOnceWhenARealmsFirstKeyIsMadeWithTheDefaultPassphrase() {
        String byDefault = new StandardEnvironment().resolvePlaceholders(Properties.IAM_KEYS_PASSPHRASE);
        try (CapturedLog log = new CapturedLog(RealmKeys.class)) {
            RealmKeys careless = instance(database, byDefault);
            careless.signingKey(REALM);
            careless.signingKey(REALM);
            careless.signingKey(realm("default", "ES384"));
            careless.rotate(REALM);
            instance(database, byDefault).signingKey(REALM);

            assertEquals(1, log.at(Level.WARN).size(), log.all()::toString);
            String warning = log.at(Level.WARN).getFirst();
            assertTrue(warning.contains("chthonios.service.iam.keys.passphrase"), warning);
            assertTrue(warning.contains("'default'"), warning);

            careless.rotate(realm("partners", "ES256"));
            assertEquals(2, log.at(Level.WARN).size(), log.all()::toString);
            keys.signingKey(realm("careful", "ES256"));
            assertEquals(2, log.at(Level.WARN).size(), log.all()::toString);
            assertFalse(log.all().toString().contains(byDefault), log.all()::toString);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"RS256", "PS256"})
    void refusesATokenSignedWithThePublicKeyAsASecret(String algorithm) throws Exception {
        Realm realm = realm("default", algorithm);
        JWK key = keys.signingKey(realm);
        JwtDecoder decoder = keys.decoder(realm);
        RSAKey published = (RSAKey) keys.publicKeys(realm).getKeys().getFirst();
        byte[] der = published.toRSAPublicKey().getEncoded();
        String pem = "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(der) + "\n-----END PUBLIC KEY-----";
        for (byte[] secret : List.of(der, pem.getBytes(StandardCharsets.UTF_8), (pem + "\n")
                .getBytes(StandardCharsets.UTF_8), published.toJSONString().getBytes(StandardCharsets.UTF_8))) {
            SignedJWT forged = new SignedJWT(header("HS256", key.getKeyID()).build(), claims(realm).build());
            forged.sign(new MACSigner(secret));
            assertThrows(BadJwtException.class, () -> decoder.decode(forged.serialize()));
        }
        assertEquals("bob", decoder.decode(token(realm, key)).getSubject());
    }

    @Test
    void refusesAnRs256TokenInAPs256Realm() throws Exception {
        Realm realm = realm("default", "PS256");
        JWK key = keys.signingKey(realm);
        // The same numbers without a fixed algorithm, as an attacker's tool would hold them.
        JWK free = new RSAKey.Builder(key.toRSAKey()).algorithm(null).build();
        String token = sign(header("RS256", key.getKeyID()).build(), free, claims(realm).build());
        assertThrows(BadJwtException.class, () -> keys.decoder(realm).decode(token));
        assertEquals("bob", keys.decoder(realm).decode(token(realm, key)).getSubject());
    }

    @Test
    void refusesATokenFromAnotherRealmOrAlgorithm() throws Exception {
        Realm partners = realm("partners", "ES256");
        JWK key = keys.signingKey(REALM);
        JWK partnersKey = keys.signingKey(partners);
        JwtDecoder decoder = keys.decoder(REALM);

        assertThrows(BadJwtException.class, () -> decoder.decode(token(partners, partnersKey)));
        assertThrows(BadJwtException.class, () -> decoder.decode(token(REALM, partnersKey)));
        assertThrows(JwtException.class, () -> decoder.decode(token(partners, key)));
        assertThrows(BadJwtException.class, () -> decoder.decode(new PlainJWT(claims(REALM).build()).serialize()));

        Realm changed = realm("default", "ES384");
        JWK changedKey = keys.signingKey(changed);
        assertEquals(Set.of(changedKey.getKeyID()), published(keys, changed));
        assertThrows(BadJwtException.class, () -> keys.decoder(changed).decode(token(REALM, key)));
        assertEquals("bob", keys.decoder(changed).decode(token(changed, changedKey)).getSubject());
    }

    @Test
    void allowsFiveSecondsOfClockDifferenceAndNeedsAnExpiry() throws Exception {
        JWK key = keys.signingKey(REALM);
        JwtDecoder decoder = keys.decoder(REALM);
        Instant now = clock.instant();
        JWSHeader header = header("ES256", key.getKeyID()).build();

        String early = sign(header, key, claims(REALM).notBeforeTime(Date.from(now.plusSeconds(6))).build());
        assertThrows(JwtException.class, () -> decoder.decode(early));
        String expires = sign(header, key, claims(REALM).expirationTime(Date.from(now.plusSeconds(10))).build());
        clock.advance(Duration.ofSeconds(15));
        assertEquals("bob", decoder.decode(expires).getSubject());
        clock.advance(Duration.ofSeconds(1));
        assertThrows(JwtException.class, () -> decoder.decode(expires));
        String endless = sign(header, key, claims(REALM).expirationTime(null).build());
        assertThrows(JwtException.class, () -> decoder.decode(endless));
    }

    @Test
    void ignoresKeysTheTokenBringsWithIt() throws Exception {
        JWK key = keys.signingKey(REALM);
        JWK stranger = strangersKey();
        JwtDecoder decoder = keys.decoder(REALM);
        for (String kid : new String[]{stranger.getKeyID(), key.getKeyID(), null}) {
            String token = sign(header("ES256", kid).jwk(stranger.toPublicJWK())
                    .jwkURL(URI.create("http://127.0.0.1:1/jwks")).x509CertURL(URI.create("http://127.0.0.1:1/x5u"))
                    .build(), stranger, claims(REALM).build());
            assertThrows(BadJwtException.class, () -> decoder.decode(token));
        }
        String unnamed = sign(header("ES256", null).build(), key, claims(REALM).build());
        assertThrows(BadJwtException.class, () -> decoder.decode(unnamed));
    }

    @Test
    void unknownKeysCauseOneReadEveryFiveSecondsForEachRealm() throws Exception {
        Realm partners = realm("partners", "ES256");
        JWK key = keys.signingKey(REALM);
        keys.signingKey(partners);
        String unknown = token(REALM, strangersKey());
        String unknownToPartners = token(partners, strangersKey());
        hooked.up();

        Callable<Boolean> refused = () -> {
            assertThrows(BadJwtException.class, () -> keys.decoder(REALM).decode(unknown));
            return true;
        };
        together(refused, refused, refused, refused, refused, refused);
        assertEquals(1, hooked.connections());

        assertThrows(BadJwtException.class, () -> keys.decoder(partners).decode(unknownToPartners));
        assertEquals(2, hooked.connections());

        clock.advance(Duration.ofMillis(4999));
        refused.call();
        keys.decoder(REALM).decode(token(REALM, key));
        assertEquals(2, hooked.connections());
        clock.advance(Duration.ofMillis(1));
        refused.call();
        refused.call();
        assertEquals(3, hooked.connections());
    }

    @Test
    void anUnknownKeyOnAnExpiredCacheCausesOneReadNotTwo() throws Exception {
        keys.signingKey(REALM);
        clock.advance(Duration.ofMinutes(1));
        String unknown = token(REALM, strangersKey());
        hooked.up();

        assertThrows(BadJwtException.class, () -> keys.decoder(REALM).decode(unknown));
        assertThrows(BadJwtException.class, () -> keys.decoder(REALM).decode(unknown));

        assertEquals(1, hooked.connections());
    }

    @Test
    void aKnownKeyOutlivesTheDatabaseUntilTheCacheExpires() throws Exception {
        JWK key = keys.signingKey(REALM);
        JwtDecoder decoder = keys.decoder(REALM);
        String unknown = token(REALM, strangersKey());
        hooked.down();

        assertThrows(SourceUnavailableException.class, () -> decoder.decode(unknown));
        assertThrows(SourceUnavailableException.class, () -> decoder.decode(unknown));
        assertEquals(1, hooked.connections());
        assertThrows(SourceUnavailableException.class, () -> keys.rotate(REALM));
        clock.advance(Duration.ofSeconds(59));
        assertEquals(key, keys.signingKey(REALM));
        assertEquals("bob", decoder.decode(token(REALM, key)).getSubject());

        clock.advance(Duration.ofSeconds(1));
        String known = token(REALM, key);
        assertThrows(SourceUnavailableException.class, () -> keys.signingKey(REALM));
        assertThrows(SourceUnavailableException.class, () -> keys.publicKeys(REALM));
        assertThrows(SourceUnavailableException.class, () -> decoder.decode(known));

        hooked.up();
        assertEquals(key, keys.signingKey(REALM));
        assertEquals("bob", decoder.decode(known).getSubject());
    }

    @Test
    void callersWaitingForAFailingReadShareItsFailure() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        hooked.hook(connection -> {
            release.await(30, TimeUnit.SECONDS);
            throw new SQLException("down");
        });
        List<Thread> threads = new ArrayList<>();
        List<FutureTask<JWK>> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            FutureTask<JWK> task = new FutureTask<>(() -> keys.signingKey(REALM));
            tasks.add(task);
            threads.add(Thread.ofPlatform().daemon().start(task));
        }
        Instant limit = Instant.now().plusSeconds(20);
        while (!threads.stream().allMatch(t -> t.getState() == Thread.State.WAITING
                || t.getState() == Thread.State.TIMED_WAITING)) {
            assertTrue(Instant.now().isBefore(limit), "the callers did not all wait");
            Thread.onSpinWait();
        }
        release.countDown();

        for (FutureTask<JWK> task : tasks) {
            Exception failure = assertThrows(Exception.class, () -> task.get(20, TimeUnit.SECONDS));
            assertInstanceOf(SourceUnavailableException.class, failure.getCause());
        }
        assertEquals(1, hooked.connections());
    }

    @Test
    void twoRotationsAtOnceLeaveOneActiveKey() throws Exception {
        JWK old = keys.signingKey(REALM);
        CyclicBarrier start = new CyclicBarrier(2);
        HookedDataSource.Hook meet = connection -> {
            if (connection == 1) {
                start.await(10, TimeUnit.SECONDS);
            }
        };
        hooked.hook(meet);
        otherHooked.hook(meet);

        together(() -> rotated(keys), () -> rotated(other));

        assertEquals(1, activeRows());
        clock.advance(Duration.ofMinutes(3));
        JWK current = keys.signingKey(REALM);
        assertNotEquals(old, current);
        assertEquals(current, other.signingKey(REALM));
        assertTrue(published(keys, REALM).contains(old.getKeyID()));
    }

    @Test
    void aRotationRacingTheFirstKeyLeavesOneActiveKey() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        hooked.hook(connection -> {
            if (connection == 3) {
                start.await(10, TimeUnit.SECONDS);
            }
        });
        otherHooked.hook(connection -> {
            if (connection == 1) {
                start.await(10, TimeUnit.SECONDS);
            }
        });

        together(() -> keys.signingKey(REALM), () -> rotated(other));

        assertEquals(1, activeRows());
        clock.advance(Duration.ofMinutes(3));
        assertEquals(activeKid(), keys.signingKey(REALM).getKeyID());
        assertEquals(keys.signingKey(REALM), other.signingKey(REALM));
    }

    @Test
    void aFailedRotationKeepsTheOldKeyActive() {
        JWK old = keys.signingKey(REALM);
        jdbc.execute("alter table realm_keys add constraint no_more check (retired is null)");

        assertThrows(SourceUnavailableException.class, () -> keys.rotate(REALM));

        assertEquals(1, rows());
        assertEquals(old, instance(database, PASSPHRASE).signingKey(REALM));
    }

    @Test
    void aKeyMadeInsideACallersTransactionOutlivesItsRollback() {
        JWK key = new TransactionTemplate(new JdbcTransactionManager(hooked)).execute(status -> {
            status.setRollbackOnly();
            return keys.signingKey(REALM);
        });

        assertEquals(key, other.signingKey(REALM));
    }

    @Test
    void aStoredKeyHidesItsEncryptedValue() {
        keys.signingKey(REALM);
        String encrypted = jdbc.queryForObject("select private_jwk from realm_keys", String.class);

        String shown = new RealmKeyStore(jdbc, PASSPHRASE, clock, FEW_ITERATIONS).read(REALM).toString();

        assertFalse(shown.contains(encrypted));
    }

    private static boolean rotated(RealmKeys instance) {
        instance.rotate(REALM);
        return true;
    }

    private RealmKeys instance(DataSource dataSource, String passphrase) {
        return new RealmKeys(new JdbcTemplate(dataSource), passphrase, TTL, clock, FEW_ITERATIONS);
    }

    private String activeKid() {
        return jdbc.queryForObject("select kid from realm_keys where active = true", String.class);
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from realm_keys", Integer.class);
    }

    private int activeRows() {
        return jdbc.queryForObject("select count(*) from realm_keys where active = true", Integer.class);
    }

    private static Set<String> published(RealmKeys instance, Realm realm) {
        return instance.publicKeys(realm).getKeys().stream().map(JWK::getKeyID).collect(Collectors.toSet());
    }

    private static JWK strangersKey() throws Exception {
        return new ECKeyGenerator(Curve.P_256).keyID(UUID.randomUUID().toString()).generate();
    }

    private JWTClaimsSet.Builder claims(Realm realm) {
        Instant now = clock.instant();
        return new JWTClaimsSet.Builder().issuer(realm.issuer()).subject("bob").issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(TTL)));
    }

    private static JWSHeader.Builder header(String algorithm, String kid) {
        return new JWSHeader.Builder(JWSAlgorithm.parse(algorithm)).type(JOSEObjectType.JWT).keyID(kid);
    }

    private String token(Realm realm, JWK key) throws Exception {
        return sign(header(realm.algorithm(), key.getKeyID()).build(), key, claims(realm).build());
    }

    private static String sign(JWSHeader header, JWK key, JWTClaimsSet claims) throws Exception {
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new DefaultJWSSignerFactory().createJWSSigner(key, header.getAlgorithm()));
        return jwt.serialize();
    }

    /** Runs each call on a thread of its own, all released at once. */
    @SafeVarargs
    private static <T> List<T> together(Callable<? extends T>... calls) throws Exception {
        CyclicBarrier start = new CyclicBarrier(calls.length);
        List<FutureTask<T>> tasks = new ArrayList<>();
        for (Callable<? extends T> call : calls) {
            FutureTask<T> task = new FutureTask<>(() -> {
                start.await(10, TimeUnit.SECONDS);
                return call.call();
            });
            tasks.add(task);
            Thread.ofPlatform().daemon().start(task);
        }
        List<T> results = new ArrayList<>();
        for (FutureTask<T> task : tasks) {
            results.add(task.get(30, TimeUnit.SECONDS));
        }
        return results;
    }

    private static Realm realm(String name, String algorithm) {
        return new Realm(name, "https://iam.test/realms/" + name, algorithm, PasswordForToken.EVERYONE,
                new UserChain(List.of()), List.of());
    }

    private static final class TestClock extends Clock {
        private volatile Instant now = Instant.parse("2026-12-13T00:00:00Z");

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
