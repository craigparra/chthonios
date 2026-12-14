package org.chthonios.iam.realm.browser;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.conf.Properties.IAM_KEYS_PASSPHRASE;

/**
 * Random bearer values, their lookup keys and authenticated protection of pending browser requests.
 *
 * @since 1.0.0
 */
@Component
public final class BrowserSecrets {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();
    private static final int IV_BYTES = 12;
    private final SecretKey key;

    /** @param passphrase the stable IAM passphrase shared between replicas */
    public BrowserSecrets(@Value(IAM_KEYS_PASSPHRASE) String passphrase) {
        if (passphrase.isBlank()) {
            throw new IllegalArgumentException("Missing IAM passphrase");
        }
        var spec = new PBEKeySpec(passphrase.toCharArray(), "chthonios/iam/browser/attempt/v1".getBytes(UTF_8),
                600_000, 256);
        try {
            key = new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), "AES");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot derive the browser encryption key", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** @return 256 random bits encoded as unpadded base64url */
    public static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return URL.encodeToString(bytes);
    }

    /**
     * @param value an opaque bearer or correlation value
     * @return its SHA-256 lookup key
     */
    public static String digest(String value) {
        try {
            return URL.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * @param stateDigest record-specific authenticated context
     * @param payload data for IAM to recover later
     * @return the encoded encrypted record
     */
    public String encrypt(String stateDigest, byte[] payload) {
        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, iv, stateDigest).doFinal(payload);
            return URL.encodeToString(ByteBuffer.allocate(iv.length + encrypted.length).put(iv).put(encrypted).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot protect browser request", e);
        }
    }

    /**
     * @param stateDigest expected authenticated context
     * @param payload encoded encrypted record
     * @return the original data when authentication succeeds
     */
    public Optional<byte[]> decrypt(String stateDigest, String payload) {
        try {
            byte[] bytes = Base64.getUrlDecoder().decode(payload);
            if (bytes.length < IV_BYTES + 16) {
                return Optional.empty();
            }
            return Optional.of(cipher(Cipher.DECRYPT_MODE, bytes, stateDigest)
                    .doFinal(bytes, IV_BYTES, bytes.length - IV_BYTES));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Cipher cipher(int mode, byte[] iv, String stateDigest) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, iv, 0, IV_BYTES));
        cipher.updateAAD(stateDigest.getBytes(UTF_8));
        return cipher;
    }
}
