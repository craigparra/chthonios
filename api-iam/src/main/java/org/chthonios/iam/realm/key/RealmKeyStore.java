package org.chthonios.iam.realm.key;

import com.nimbusds.jose.jwk.JWK;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.security.crypto.encrypt.Encryptors;
import org.springframework.security.crypto.encrypt.TextEncryptor;
import org.springframework.security.crypto.keygen.KeyGenerators;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.text.ParseException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The {@code realm_keys} table. Private keys are encrypted before they are written. Every database failure is a
 * {@link SourceUnavailableException}.
 *
 * @since 1.0.0
 */
final class RealmKeyStore {

    private static final int SALT_BYTES = 16;

    private final JdbcTemplate jdbc;
    private final String passphrase;
    private final TransactionTemplate ownTransaction;

    /**
     * @param jdbc       the IAM database
     * @param passphrase what private keys are encrypted with
     */
    RealmKeyStore(JdbcTemplate jdbc, String passphrase) {
        this.jdbc = jdbc;
        this.passphrase = passphrase;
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
     * Stores the realm's first key as active.
     *
     * @param realm the realm
     * @param key   the new key, with its private part
     * @param now   when it was made
     * @return false when the realm already has an active key, which is left alone
     */
    boolean insert(Realm realm, JWK key, Instant now) {
        return unlessAnotherIsActive(realm, () -> insertActive(realm, key, now));
    }

    /**
     * Retires the active key, if there is one, and stores another in its place, or changes nothing.
     *
     * @param realm         the realm
     * @param key           the new key, with its private part
     * @param now           when the old key retired and the new one was made
     * @param retiredBefore the realm's keys retired before this are deleted
     * @return false when another instance stored an active key first
     * @throws IllegalStateException when the active key was encrypted with another passphrase
     */
    boolean replace(Realm realm, JWK key, Instant now, Instant retiredBefore) {
        return unlessAnotherIsActive(realm, () -> {
            for (StoredKey active : query(realm, " and active = true for update")) {
                // An instance with the wrong passphrase must not store a key the others cannot read.
                decrypt(realm, active);
                jdbc.update("update realm_keys set active = null, retired = ? where kid = ?", utc(now), active.kid());
            }
            jdbc.update("delete from realm_keys where realm = ? and retired < ?", realm.name(), utc(retiredBefore));
            insertActive(realm, key, now);
        });
    }

    /**
     * @param realm  the realm
     * @param stored one of its keys
     * @return the key with its private part
     * @throws IllegalStateException when it was encrypted with another passphrase
     */
    JWK decrypt(Realm realm, StoredKey stored) {
        try {
            return JWK.parse(encryptor(stored.salt()).decrypt(stored.encryptedKey()));
        } catch (IllegalStateException | IllegalArgumentException | ParseException e) {
            // The cause is left out because a parser may quote what it read.
            throw new IllegalStateException("Set chthonios.service.iam.keys.passphrase to the passphrase that "
                    + "encrypted the keys of realm '" + realm.name() + "'.");
        }
    }

    private List<StoredKey> query(Realm realm, String rest) {
        return jdbc.query("select kid, public_jwk, private_jwk, salt, retired, active from realm_keys "
                        + "where realm = ? and algorithm = ?" + rest,
                (rs, row) -> {
                    OffsetDateTime retired = rs.getObject("retired", OffsetDateTime.class);
                    String kid = rs.getString("kid");
                    return new StoredKey(kid, publicKey(realm, kid, rs.getString("public_jwk")),
                            rs.getString("private_jwk"), rs.getString("salt"),
                            retired == null ? null : retired.toInstant(), rs.getBoolean("active"));
                }, realm.name(), realm.algorithm());
    }

    private void insertActive(Realm realm, JWK key, Instant now) {
        String salt = HexFormat.of().formatHex(KeyGenerators.secureRandom(SALT_BYTES).generateKey());
        String encrypted = encryptor(salt).encrypt(key.toJSONString());
        // Setting the parameters here keeps the encrypted key out of JdbcTemplate's trace log.
        jdbc.update("insert into realm_keys (kid, realm, algorithm, public_jwk, private_jwk, salt, created, active) "
                + "values (?, ?, ?, ?, ?, ?, ?, true)", ps -> {
            ps.setString(1, key.getKeyID());
            ps.setString(2, realm.name());
            ps.setString(3, realm.algorithm());
            ps.setString(4, key.toPublicJWK().toJSONString());
            ps.setString(5, encrypted);
            ps.setString(6, salt);
            ps.setObject(7, utc(now));
        });
    }

    private boolean unlessAnotherIsActive(Realm realm, Runnable work) {
        return available(realm, () -> {
            try {
                return ownTransaction.execute(status -> {
                    work.run();
                    return true;
                });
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

    @SuppressWarnings("deprecation")
    private TextEncryptor encryptor(String salt) {
        return Encryptors.delux(passphrase, salt);
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /**
     * One row.
     *
     * @param kid          the key's ID
     * @param publicKey    the public part
     * @param encryptedKey the whole key, encrypted
     * @param salt         the salt it was encrypted with
     * @param retired      when it stopped signing, or null
     * @param active       whether it is the one that signs
     */
    record StoredKey(String kid, JWK publicKey, String encryptedKey, String salt, Instant retired, boolean active) {

        /** Leaves the encrypted key out, so logging a row cannot leak it. */
        @Override
        public String toString() {
            return "StoredKey[kid=" + kid + ", retired=" + retired + ", active=" + active + "]";
        }
    }
}
