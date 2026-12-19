package org.chthonios.encryption.service;

import org.chthonios.core.lang.BadRequestException;
import org.apache.commons.lang3.StringUtils;

import org.jasypt.digest.StandardStringDigester;
import org.jasypt.digest.StringDigester;
import org.jasypt.encryption.StringEncryptor;
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor;
import org.jasypt.iv.RandomIvGenerator;
import org.jasypt.registry.AlgorithmRegistry;
import org.jasypt.salt.StringFixedSaltGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

import static org.chthonios.core.conf.Properties.ENCRYPTION_DEFAULT_ITERATIONS;
import static org.chthonios.core.conf.Properties.ENCRYPTION_DEFAULT_PASSPHRASE;
import static org.chthonios.core.conf.Properties.ENCRYPTION_DEFAULT_SALT;

/**
 * <p>The Encryption service provides bus access to simplified cryptography
 * operations.  It is a singleton facade over {@see http://www.jasypt.org/},
 * supporting, unidirectional and bidirectional encryption (for text)./p>
 *
 * @since 1.0.0
 */
@Component
public class EncryptionService {

    @Value(ENCRYPTION_DEFAULT_PASSPHRASE)
    private String defaultPassphrase;
    @Value(ENCRYPTION_DEFAULT_SALT)
    private String defaultSalt;
    @Value(ENCRYPTION_DEFAULT_ITERATIONS)
    private String defaultIterations;

    /**
     * Encrypts the given value using the supplied password and the default algorithm.
     *
     * @param password the passphrase used for PBE encryption
     * @param value    the plain-text string to encrypt
     * @return the Base64-encoded encrypted string
     * @throws Exception if encryption fails
     */
    public String encrypt(String password, String value) throws Exception {
        return this.getEncryptor(password, null).encrypt(value);
    }

    /**
     * Encrypts the given value using the supplied password and the specified algorithm.
     *
     * @param password  the passphrase used for PBE encryption
     * @param algorithm the PBE algorithm name (e.g. {@code PBEWITHHMACSHA1ANDAES_128}); must be a supported algorithm
     * @param value     the plain-text string to encrypt
     * @return the Base64-encoded encrypted string
     * @throws Exception if encryption fails or the algorithm is unsupported
     */
    public String encrypt(String password, String algorithm, String value) throws Exception {
        return this.getEncryptor(password, algorithm).encrypt(value);
    }

    /**
     * Decrypts the given Base64-encoded value using the supplied password and the default algorithm.
     *
     * @param password the passphrase used for PBE decryption
     * @param value    the Base64-encoded encrypted string to decrypt
     * @return the decrypted plain-text string
     * @throws Exception if decryption fails (e.g. incorrect password)
     */
    public String decrypt(String password, String value) throws Exception {
        return this.getEncryptor(password, null).decrypt(value);
    }

    /**
     * Decrypts the given Base64-encoded value using the supplied password and the specified algorithm.
     *
     * @param password  the passphrase used for PBE decryption
     * @param algorithm the PBE algorithm name; must be a supported algorithm
     * @param value     the Base64-encoded encrypted string to decrypt
     * @return the decrypted plain-text string
     * @throws Exception if decryption fails or the algorithm is unsupported
     */
    public String decrypt(String password, String algorithm, String value) throws Exception {
        return this.getEncryptor(password, algorithm).decrypt(value);
    }

    /**
     * Produces a one-way digest of the given value using the supplied salt, iteration count, and the default algorithm.
     *
     * @param salt       the salt string applied to the digest
     * @param iterations the number of digest iterations
     * @param value      the plain-text string to digest
     * @return the Base64-encoded digest string
     * @throws Exception if digest generation fails
     */
    public String digest(String salt, int iterations, String value) throws Exception {
        return getDigester(salt, iterations, null).digest(value);
    }

    /**
     * Produces a one-way digest of the given value using the supplied salt, iteration count, and specified algorithm.
     *
     * @param salt       the salt string applied to the digest
     * @param iterations the number of digest iterations
     * @param algorithm  the digest algorithm name (e.g. {@code MD5}, {@code SHA-256}); must be a supported algorithm
     * @param value      the plain-text string to digest
     * @return the Base64-encoded digest string
     * @throws Exception if digest generation fails or the algorithm is unsupported
     */
    public String digest(String salt, int iterations, String algorithm, String value) throws Exception {
        return getDigester(salt, iterations, algorithm).digest(value);
    }

    /**
     * Computes a digest using the configured iteration count when the supplied count is null or empty.
     *
     * @param salt salt for the digest
     * @param iterations decimal iteration count, or null or empty to use the service default
     * @param algorithm digest algorithm, or null to use the default
     * @param value text to digest
     * @return the Base64-encoded digest
     * @throws Exception if the iteration count or algorithm is invalid or digest generation fails
     */
    public String digest(String salt, String iterations, String algorithm, String value) throws Exception {
        int count = Integer.parseInt(StringUtils.defaultIfEmpty(iterations, defaultIterations));
        return digest(salt, count, algorithm, value);
    }

    /**
     * Returns all supported encryption (PBE) and digest algorithms available via Jasypt's {@link AlgorithmRegistry}.
     *
     * @return a map with {@code "digest"} and {@code "encrypt"} keys, each containing a list of supported algorithm names
     */
    public Map<String, List<String>> listAlgorithms() {
        var digestAlgorithms = new ArrayList<String>();
        var pbeAlgorithms = new ArrayList<String>();
        for (var alg : AlgorithmRegistry.getAllDigestAlgorithms()) {
            digestAlgorithms.add(alg.toString());
        }
        for (var alg : AlgorithmRegistry.getAllPBEAlgorithms()) {
            pbeAlgorithms.add(alg.toString());
        }

        return Map.ofEntries(
                Map.entry("digest", digestAlgorithms),
                Map.entry("encrypt", pbeAlgorithms)
        );
    }

    private StringEncryptor getEncryptor(String password, String algorithm) throws Exception {
        StandardPBEStringEncryptor encryptor = new StandardPBEStringEncryptor();
        encryptor.setPassword(StringUtils.defaultIfEmpty(password, defaultPassphrase));
        if (StringUtils.isNotEmpty(algorithm)) {
            if (AlgorithmRegistry.getAllPBEAlgorithms().contains(algorithm)) {
                encryptor.setAlgorithm(algorithm);
                // AES needs an initialisation vector. Jasypt stores it in front of the encrypted value.
                if (algorithm.toUpperCase(Locale.ROOT).contains("AES")) encryptor.setIvGenerator(new RandomIvGenerator());
            } else {
                throw new BadRequestException(String.format("Unsupported encryptor algorithm: %s. Supported algorithms are %s.", algorithm, AlgorithmRegistry.getAllPBEAlgorithms().toString()));
            }
        }
        return encryptor;
    }

    /**
     * Creates and configures a {@link StringDigester} with the given salt, iteration count, and optional algorithm.
     *
     * @param salt       the fixed salt string for the digester
     * @param iterations the number of digest iterations
     * @param algorithm  the optional digest algorithm name; when {@code null} or blank the Jasypt default is used
     * @return a fully configured {@link StringDigester}
     * @throws Exception if the specified algorithm is not supported
     */
    protected StringDigester getDigester(String salt, Integer iterations, String algorithm) throws Exception {
        StandardStringDigester digester = new StandardStringDigester();
        digester.setIterations(iterations);
        String effectiveSalt = StringUtils.defaultIfEmpty(salt, defaultSalt);
        StringFixedSaltGenerator saltGenerator = new StringFixedSaltGenerator(effectiveSalt);
        digester.setSaltSizeBytes(effectiveSalt.length());
        digester.setSaltGenerator(saltGenerator);

        if (StringUtils.isNotEmpty(algorithm)) {
            if (AlgorithmRegistry.getAllDigestAlgorithms().contains(algorithm)) {
                digester.setAlgorithm(algorithm);
            } else {
                throw new BadRequestException(String.format("Unsupported digest algorithm: %s. Supported algorithms are %s.", algorithm, AlgorithmRegistry.getAllDigestAlgorithms().toString()));
            }
        }
        return digester;
    }
}
