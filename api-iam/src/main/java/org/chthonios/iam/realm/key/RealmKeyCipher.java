package org.chthonios.iam.realm.key;

import org.springframework.security.crypto.encrypt.AesGcmBytesEncryptor;
import org.springframework.security.crypto.keygen.KeyGenerators;

import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Encrypts private keys with AES-256-GCM, under a key derived slowly from the passphrase and a random salt.
 *
 * @since 1.0.0
 */
final class RealmKeyCipher {

    /** The PBKDF2 rounds in use. Keys already stored cannot be read with another number. */
    static final int ITERATIONS = 600_000;

    private static final int SALT_BYTES = 16;
    private static final int KEY_BITS = 256;

    private final String passphrase;
    private final int iterations;

    /**
     * @param passphrase the passphrase
     * @param iterations the PBKDF2 rounds; {@link #ITERATIONS} outside tests
     */
    RealmKeyCipher(String passphrase, int iterations) {
        this.passphrase = passphrase;
        this.iterations = iterations;
    }

    /**
     * @param text what to encrypt
     * @return the encrypted value, with a salt and an initialisation vector of its own
     */
    Encrypted encrypt(String text) {
        String salt = HexFormat.of().formatHex(KeyGenerators.secureRandom(SALT_BYTES).generateKey());
        byte[] value = encryptor(salt).encrypt(text.getBytes(StandardCharsets.UTF_8));
        return new Encrypted(Base64.getEncoder().encodeToString(value), salt);
    }

    /**
     * @param encrypted an encrypted value
     * @return the text, or empty when it was encrypted with another passphrase or is damaged
     */
    Optional<String> decrypt(Encrypted encrypted) {
        try {
            byte[] text = encryptor(encrypted.salt()).decrypt(Base64.getDecoder().decode(encrypted.value()));
            return Optional.of(new String(text, StandardCharsets.UTF_8));
        } catch (IllegalStateException | IllegalArgumentException | IndexOutOfBoundsException e) {
            return Optional.empty();
        }
    }

    // Spring can derive the key itself, but with its own number of rounds, which an upgrade could change.
    private AesGcmBytesEncryptor encryptor(String salt) {
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), HexFormat.of().parseHex(salt), iterations, KEY_BITS);
        try {
            SecretKey key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec);
            return AesGcmBytesEncryptor.withSecretKey(key).build();
        } catch (GeneralSecurityException e) {
            throw new UnsupportedOperationException("This Java runtime cannot derive keys with PBKDF2", e);
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * @param value the encrypted text in Base64, starting with its initialisation vector
     * @param salt  the salt in hexadecimal
     */
    record Encrypted(String value, String salt) {

        /** Leaves the value out, so logging cannot leak it. */
        @Override
        public String toString() {
            return "Encrypted[]";
        }
    }
}
