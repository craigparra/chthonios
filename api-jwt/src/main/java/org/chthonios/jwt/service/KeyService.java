package org.chthonios.jwt.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.MacAlgorithm;
import io.jsonwebtoken.security.SecureDigestAlgorithm;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemWriter;
import org.chthonios.core.lang.BadRequestException;
import org.springframework.stereotype.Component;

import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.List;

/**
 * Derives signing and verifying keys from an issuer's passphrase, and exports them as PEM.
 *
 * <p>The same passphrase and algorithm always give the same key, so no key needs to be stored.
 * HMAC algorithms (HS256/384/512) use one shared secret. RSA (RS and PS) and elliptic curve (ES)
 * algorithms use a key pair. The {@code none} algorithm has no key.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class KeyService {

    /** Name of the JWT algorithm for tokens without a signature. */
    public static final String NONE = "none";

    // Listed here because the library's registry also holds algorithms this service does not offer.
    private static final List<String> ALGORITHMS = List.of(
            NONE,
            "HS256", "HS384", "HS512",
            "RS256", "RS384", "RS512",
            "PS256", "PS384", "PS512",
            "ES256", "ES384", "ES512");

    /**
     * Finds a signing algorithm by its exact JWT name.
     *
     * @param name JWT algorithm name, such as {@code RS256}
     * @return the algorithm
     * @throws BadRequestException if the name is not a supported algorithm, or is {@link #NONE}
     */
    public SecureDigestAlgorithm<?, ?> getAlgorithm(String name) throws BadRequestException {
        if (!ALGORITHMS.contains(name)) {
            throw new BadRequestException("Unknown algorithm '" + name + "'. Use one of: "
                    + String.join(", ", ALGORITHMS) + ".");
        }
        if (NONE.equals(name)) {
            throw new BadRequestException("The none algorithm has no key.");
        }
        return Jwts.SIG.get().forKey(name);
    }

    /**
     * Derives the key that signs tokens: the shared secret, or the private half of the key pair.
     *
     * @param secret issuer passphrase
     * @param algorithm JWT algorithm name
     * @return the signing key
     * @throws Exception if the algorithm is not supported or the key cannot be generated
     */
    public Key getSigningKey(String secret, String algorithm) throws Exception {
        return getAlgorithm(algorithm) instanceof MacAlgorithm mac
                ? getSharedKey(secret, mac) : getKeyPair(secret, algorithm).getPrivate();
    }

    /**
     * Derives the key that verifies tokens: the shared secret, or the public half of the key pair.
     *
     * @param secret issuer passphrase
     * @param algorithm JWT algorithm name
     * @return the verifying key
     * @throws Exception if the algorithm is not supported or the key cannot be generated
     */
    public Key getVerifyingKey(String secret, String algorithm) throws Exception {
        return getAlgorithm(algorithm) instanceof MacAlgorithm mac
                ? getSharedKey(secret, mac) : getKeyPair(secret, algorithm).getPublic();
    }

    /**
     * Exports the issuer's keys as PEM.
     *
     * @param secret issuer passphrase
     * @param algorithm JWT algorithm name
     * @return the PEM-encoded keys
     * @throws Exception if the algorithm is not supported or the key cannot be generated
     */
    String getVerifyingKeyAsPem(String secret, String algorithm) throws Exception {
        if (getAlgorithm(algorithm) instanceof MacAlgorithm mac) {
            return toPem(getSharedKey(secret, mac), "PRIVATE KEY");
        }
        var pair = getKeyPair(secret, algorithm);
        return toPem(pair.getPrivate(), "PRIVATE KEY") + "\n" + toPem(pair.getPrivate(), "PUBLIC KEY");
    }

    private Key getSharedKey(String secret, MacAlgorithm algorithm) throws Exception {
        return algorithm.key().random(seededRandom(secret)).build();
    }

    private KeyPair getKeyPair(String secret, String algorithm) throws Exception {
        var signature = (io.jsonwebtoken.security.SignatureAlgorithm) getAlgorithm(algorithm);
        return signature.keyPair().random(seededRandom(secret)).build();
    }

    private SecureRandom seededRandom(String secret) throws Exception {
        // Must be SHA1PRNG: seeded before first use, it always gives the same sequence. Other
        // algorithms mix the seed with real randomness, so the key would change on every call.
        var random = SecureRandom.getInstance("SHA1PRNG");
        random.setSeed(secret.getBytes(StandardCharsets.UTF_8));
        return random;
    }

    private String toPem(Key key, String label) throws Exception {
        var pem = new StringWriter();
        try (var writer = new PemWriter(pem)) {
            writer.writeObject(new PemObject(label, key.getEncoded()));
        }
        return pem.toString();
    }
}
