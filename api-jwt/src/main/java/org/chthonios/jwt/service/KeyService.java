package org.chthonios.jwt.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.MacAlgorithm;
import io.jsonwebtoken.security.SecureDigestAlgorithm;
import org.apache.commons.lang3.StringUtils;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemWriter;
import org.chthonios.core.lang.BadRequestException;
import org.springframework.stereotype.Component;
import org.springframework.util.ConcurrentLruCache;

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

    private static final int MAX_KEY_PAIRS = 100;

    // Listed here because the library's registry also holds algorithms this service does not offer.
    private static final List<String> ALGORITHMS = List.of(
            NONE,
            "HS256", "HS384", "HS512",
            "RS256", "RS384", "RS512",
            "PS256", "PS384", "PS512",
            "ES256", "ES384", "ES512");

    // An RSA key pair can take half a second to build, so keep the recently used ones.
    private final ConcurrentLruCache<KeyPairId, KeyPair> keyPairs =
            new ConcurrentLruCache<>(MAX_KEY_PAIRS, this::buildKeyPair);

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
     * Exports an issuer's keys as PEM: the public key, and the private key only when asked for.
     *
     * <p>An HMAC algorithm has no public key, so its shared secret counts as the private key.</p>
     *
     * @param secret issuer passphrase
     * @param algorithm JWT algorithm name
     * @param includePrivate whether to include the private key or shared secret
     * @return the PEM-encoded keys, private key first
     * @throws BadRequestException if the algorithm is not supported, or has no key that can be exported
     * @throws Exception if the key cannot be generated
     */
    public String exportPem(String secret, String algorithm, boolean includePrivate) throws Exception {
        if (getAlgorithm(algorithm) instanceof MacAlgorithm mac) {
            if (!includePrivate) {
                throw new BadRequestException(algorithm + " has no public key. Ask for the private key to export its secret.");
            }
            return toPem(getSharedKey(secret, mac), "SECRET KEY");
        }
        var pair = getKeyPair(secret, algorithm);
        var publicPem = toPem(pair.getPublic(), "PUBLIC KEY");
        return includePrivate ? toPem(pair.getPrivate(), "PRIVATE KEY") + "\n" + publicPem : publicPem;
    }

    /**
     * Checks a configured algorithm for a service that trusts the tokens it verifies. Such a
     * service must not use {@link #NONE}, because anyone can write an unsigned token.
     *
     * @param algorithm configured JWT algorithm name; blank means the default
     * @param property name of the setting, for the error message
     * @throws IllegalStateException if the algorithm cannot sign tokens
     */
    public static void requireSigningAlgorithm(String algorithm, String property) {
        if (StringUtils.isEmpty(algorithm)) return;
        if (NONE.equals(algorithm) || !ALGORITHMS.contains(algorithm)) {
            throw new IllegalStateException("Set " + property + " to a signing algorithm, not '" + algorithm
                    + "'. Use one of: " + String.join(", ", ALGORITHMS.subList(1, ALGORITHMS.size())) + ".");
        }
    }

    private Key getSharedKey(String secret, MacAlgorithm algorithm) throws Exception {
        return algorithm.key().random(seededRandom(secret)).build();
    }

    private KeyPair getKeyPair(String secret, String algorithm) throws Exception {
        getAlgorithm(algorithm); // Refuses an unknown name before the cache sees it.
        return keyPairs.get(new KeyPairId(secret, algorithm));
    }

    private KeyPair buildKeyPair(KeyPairId id) {
        try {
            var signature = (io.jsonwebtoken.security.SignatureAlgorithm) getAlgorithm(id.algorithm());
            return signature.keyPair().random(seededRandom(id.secret())).build();
        } catch (Exception e) {
            throw new IllegalStateException("Cannot build a key pair for " + id.algorithm() + ".", e);
        }
    }

    private record KeyPairId(String secret, String algorithm) {
        /** Leaves out the passphrase. */
        @Override
        public String toString() {
            return "KeyPairId[algorithm=" + algorithm + "]";
        }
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
