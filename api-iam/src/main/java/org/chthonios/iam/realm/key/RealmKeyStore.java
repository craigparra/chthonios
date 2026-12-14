package org.chthonios.iam.realm.key;

import com.nimbusds.jose.jwk.JWK;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.key.RealmKeyCipher.Encrypted;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The {@code realm_keys} table. Private keys are encrypted before they are written. Every database failure is a
 * {@link SourceUnavailableException}.
 *
 * @since 1.0.0
 */
final class RealmKeyStore {

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RealmKeyCipher cipher;
    private final TransactionTemplate ownTransaction;

    /**
     * @param jdbc       the IAM database
     * @param passphrase what private keys are encrypted with
     * @param clock      the time
     * @param iterations how slowly the passphrase is turned into a key
     */
    RealmKeyStore(JdbcTemplate jdbc, String passphrase, Clock clock, int iterations) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.cipher = new RealmKeyCipher(passphrase, iterations);
        // PostgreSQL refuses everything in a transaction after one failed insert, so a refused insert must not
        // share a transaction with the read that follows it, nor with the caller's work.
        this.ownTransaction = new TransactionTemplate(
                new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * @param realm the realm
     * @return its keys for its configured algorithm, newest first
     */
    List<StoredKey> read(Realm realm) {
        return available(realm, () -> ownTransaction.execute(status -> query(realm, " order by created desc")));
    }

    /**
     * @param realm the realm
     * @return its keys for every algorithm it has had, in no order
     */
    List<StoredKey> readAll(Realm realm) {
        return available(realm, () -> ownTransaction.execute(status -> query(realm, "", realm.name())));
    }

    /**
     * Encrypts a key. This is slow on purpose, so it is done before any row is locked.
     *
     * @param key a new key, with its private part
     * @return the key, ready to store
     */
    NewKey encrypt(JWK key) {
        return new NewKey(key.getKeyID(), key.toPublicJWK().toJSONString(), cipher.encrypt(key.toJSONString()));
    }

    /**
     * Decrypts a key, as slowly as it was encrypted.
     *
     * @param stored a stored key
     * @return the key with its private part, or empty when it was encrypted with another passphrase
     */
    Optional<JWK> decrypt(StoredKey stored) {
        return cipher.decrypt(stored.encrypted()).flatMap(json -> {
            try {
                return Optional.of(JWK.parse(json));
            } catch (ParseException e) {
                return Optional.empty();
            }
        });
    }

    /**
     * Stores the realm's first key as active.
     *
     * @param realm the realm
     * @param key   the new key
     * @return false when the realm already has an active key, which is left alone
     */
    boolean insert(Realm realm, NewKey key) {
        return unlessAnotherIsActive(realm, () -> {
            insertActive(realm, key, clock.instant());
            return true;
        });
    }

    /**
     * Retires the active key and stores another in its place, or changes nothing. Both happen at one moment, so a
     * retired key always has a successor exactly as old as its retirement.
     *
     * @param realm       the realm
     * @param expected    the ID of the key to retire, or null when the realm has no active key
     * @param key         the new key
     * @param keepRetired the realm's keys that retired longer ago than this are deleted
     * @return false when the active key is no longer the expected one
     */
    boolean replace(Realm realm, String expected, NewKey key, Duration keepRetired) {
        return unlessAnotherIsActive(realm, () -> {
            StoredKey active = query(realm, " and active = true for update").stream().findFirst().orElse(null);
            if (!Objects.equals(expected, active == null ? null : active.kid())) {
                return false;
            }
            Instant now = clock.instant();
            if (active != null) {
                // The newest key is the one that ends up signing, so a slow clock must not make this one look older.
                if (!now.isAfter(active.created())) {
                    now = active.created().plusMillis(1);
                }
                jdbc.update("update realm_keys set active = null, retired = ? where kid = ?", utc(now), expected);
            }
            jdbc.update("delete from realm_keys where realm = ? and retired < ?", realm.name(),
                    utc(now.minus(keepRetired)));
            insertActive(realm, key, now);
            return true;
        });
    }

    private List<StoredKey> query(Realm realm, String rest) {
        return query(realm, " and algorithm = ?" + rest, realm.name(), realm.algorithm());
    }

    private List<StoredKey> query(Realm realm, String rest, Object... parameters) {
        return jdbc.query("select kid, public_jwk, private_jwk, salt, created, retired, active from realm_keys "
                        + "where realm = ?" + rest,
                (rs, row) -> {
                    OffsetDateTime retired = rs.getObject("retired", OffsetDateTime.class);
                    String kid = rs.getString("kid");
                    return new StoredKey(kid, publicKey(realm, kid, rs.getString("public_jwk")),
                            new Encrypted(rs.getString("private_jwk"), rs.getString("salt")),
                            rs.getObject("created", OffsetDateTime.class).toInstant(),
                            retired == null ? null : retired.toInstant(), rs.getBoolean("active"));
                }, parameters);
    }

    private void insertActive(Realm realm, NewKey key, Instant now) {
        // Setting the parameters here keeps the encrypted key out of JdbcTemplate's trace log.
        jdbc.update("insert into realm_keys (kid, realm, algorithm, public_jwk, private_jwk, salt, created, active) "
                + "values (?, ?, ?, ?, ?, ?, ?, true)", ps -> {
            ps.setString(1, key.kid());
            ps.setString(2, realm.name());
            ps.setString(3, realm.algorithm());
            ps.setString(4, key.publicJwk());
            ps.setString(5, key.encrypted().value());
            ps.setString(6, key.encrypted().salt());
            ps.setObject(7, utc(now));
        });
    }

    private boolean unlessAnotherIsActive(Realm realm, Supplier<Boolean> work) {
        return available(realm, () -> {
            try {
                return ownTransaction.execute(status -> work.get());
            } catch (DuplicateKeyException e) {
                return false;
            }
        });
    }

    private <T> T available(Realm realm, Supplier<T> work) {
        try {
            return work.get();
        } catch (DataAccessException | TransactionException e) {
            throw new SourceUnavailableException("The database could not be used for the keys of realm '"
                    + realm.name() + "'", e);
        }
    }

    private static JWK publicKey(Realm realm, String kid, String json) {
        try {
            return JWK.parse(json);
        } catch (ParseException e) {
            throw new SourceUnavailableException("The public key '" + kid + "' of realm '" + realm.name()
                    + "' cannot be read");
        }
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /**
     * A key ready to store.
     *
     * @param kid       the key's ID
     * @param publicJwk the public part
     * @param encrypted the whole key, encrypted
     */
    record NewKey(String kid, String publicJwk, Encrypted encrypted) {
    }

    /**
     * One row.
     *
     * @param kid       the key's ID
     * @param publicKey the public part
     * @param encrypted the whole key, encrypted
     * @param created   when it was made
     * @param retired   when another key replaced it, or null
     * @param active    whether it is the realm's newest key for its algorithm
     */
    record StoredKey(String kid, JWK publicKey, Encrypted encrypted, Instant created, Instant retired,
                     boolean active) {
    }
}
