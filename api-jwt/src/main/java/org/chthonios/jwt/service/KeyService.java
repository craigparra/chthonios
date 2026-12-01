package org.chthonios.jwt.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.bouncycastle.util.io.pem.PemObject;
import org.bouncycastle.util.io.pem.PemWriter;
import org.springframework.stereotype.Component;
import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.security.Key;
import java.security.KeyPair;
import java.security.SecureRandom;

/**
 * Service responsible for generating and exporting cryptographic signing keys for JWT operations.
 *
 * <p>Supports HMAC (HS256/384/512), RSA (RS256/384/512, PS256/384/512), and Elliptic Curve
 * (ES256/384/512) key families as defined by the JJWT library. For symmetric HMAC algorithms
 * a single {@link Key} is returned; for asymmetric RSA/EC algorithms a {@link KeyPair} is
 * generated from a passphrase-seeded {@link SecureRandom} so keys are deterministic per issuer.
 * Keys can be exported to PEM-encoded strings via {@link #getVerifyingKeyAsPem(String, String)}
 * for distribution to token consumers.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class KeyService {

    /**
     * Returns a {@link SecureRandom} instance using the default {@code SHA1PRNG} algorithm.
     *
     * @return a {@code SecureRandom} backed by {@code SHA1PRNG}
     * @throws Exception if the {@code SHA1PRNG} algorithm is unavailable
     */
    public SecureRandom getSecureRandom() throws Exception {
        // Usual default is NativePRNG
        return  getSecureRandom("SHA1PRNG");
    }

    /**
     * Returns a {@link SecureRandom} instance using the specified algorithm.
     *
     * @param algorithm the name of the {@code SecureRandom} algorithm, e.g. {@code SHA1PRNG}
     * @return a {@code SecureRandom} backed by the given algorithm
     * @throws Exception if the requested algorithm is unavailable
     */
    public SecureRandom getSecureRandom(String algorithm) throws Exception {
        // Usual default is NativePRNG
        return SecureRandom.getInstance(algorithm);
    }

    /**
     * Returns the signing {@link Key} for the given secret using the default {@code HS256} algorithm.
     *
     * @param secret the issuer passphrase used as the random seed
     * @return the signing key
     * @throws Exception if key generation fails
     */
    public Key getSigningKey (String secret ) throws Exception {
        return  getSigningKey(secret, "HS256");
    }

    /**
     * Returns the signing {@link Key} for the given secret and algorithm.
     *
     * <p>For symmetric algorithms (HS256/384/512) a secret key is returned. For asymmetric
     * algorithms (RS*, PS*, ES*) the private key from the generated pair is returned.
     * For unrecognised algorithm strings, falls back to the private key of a default RS256 pair.</p>
     *
     * @param secret    the issuer passphrase used as the random seed
     * @param algorithm the JWT signing algorithm identifier
     * @return the signing key appropriate for the algorithm
     * @throws Exception if key generation fails
     */
    public Key getSigningKey (String secret, String algorithm ) throws Exception {
        Key key;
        switch (algorithm) {
            case "HS256":
            case "HS384":
            case "HS512":
            case "RS256":
            case "RS384":
            case "RS512":
            case "PS256":
            case "PS384":
            case "PS512":
            case "ES256":
            case "ES384":
            case "ES512" :
                key = getKey(secret,algorithm);
                break;
            default:
                key = getKeyPair(secret,algorithm).getPrivate();
                break;
        }
        return key;
    }

    /**
     * Returns the verifying {@link Key} for the given secret using the default {@code HS256} algorithm.
     *
     * @param secret the issuer passphrase used as the random seed
     * @return the verifying key
     * @throws Exception if key generation fails
     */
    public Key getVerifyingKey (String secret) throws Exception {
        return getVerifyingKey(secret,"HS256");
    }

    /**
     * Returns the verifying {@link Key} for the given secret and algorithm.
     *
     * <p>For symmetric algorithms (HS256/384/512) the same secret key used for signing is
     * returned. For asymmetric algorithms (RS*, PS*, ES*) the public key from the generated
     * pair is returned. For unrecognised algorithm strings, falls back to the public key of
     * a default RS256 pair.</p>
     *
     * @param secret    the issuer passphrase used as the random seed
     * @param algorithm the JWT signing algorithm identifier
     * @return the verifying key appropriate for the algorithm
     * @throws Exception if key generation fails
     */
    public Key getVerifyingKey (String secret, String algorithm) throws Exception {
        Key key;
        switch (algorithm) {
            case "HS256":
            case "HS384":
            case "HS512":
            case "RS256":
            case "RS384":
            case "RS512":
            case "PS256":
            case "PS384":
            case "PS512":
            case "ES256":
            case "ES384":
            case "ES512" :
                key = getKey(secret,algorithm);
                break;
            default:
                key = getKeyPair(secret,algorithm).getPublic();
                break;
        }
        return key;
    }

    /**
     * Returns the verifying key as a PEM-encoded string using the default {@code HS256} algorithm.
     *
     * @param secret the issuer passphrase used as the random seed
     * @return the PEM-encoded key string
     * @throws Exception if key generation or PEM encoding fails
     */
    String getVerifyingKeyAsPem (String secret) throws Exception {
        return getVerifyingKeyAsPem(secret,"HS256");
    }

    /**
     * Returns the verifying key as a PEM-encoded string for the given algorithm.
     *
     * <p>For HMAC algorithms the private (symmetric) key is exported under the
     * {@code PRIVATE KEY} PEM label. For RSA/EC algorithms both the private and public keys
     * are exported as separate PEM blocks separated by a newline.</p>
     *
     * @param secret    the issuer passphrase used as the random seed
     * @param algorithm the JWT signing algorithm identifier
     * @return the PEM-encoded key string
     * @throws Exception if key generation or PEM encoding fails
     */
    String getVerifyingKeyAsPem (String secret, String algorithm) throws Exception {
        String key;
        switch (algorithm) {
            case "HS256":
            case "HS384":
            case "HS512":
                key = this.toPEMString(getKey(secret,algorithm),"PRIVATE KEY");
                break;
            case "RS256":
            case "RS384":
            case "RS512":
            case "PS256":
            case "PS384":
            case "PS512":
            case "ES256":
            case "ES384":
            case "ES512":
                key = this.toPEMString(getKeyPair(secret,algorithm));
                break;
            default:
                key = this.toPEMString(getKeyPair(secret,algorithm));
                break;
        }
        return key;
    }

    /**
     * Generates a symmetric or encryption {@link Key} seeded from the given secret,
     * using the default {@code SHA1PRNG} random algorithm.
     *
     * @param secret    the issuer passphrase used as the {@link SecureRandom} seed
     * @param algorithm the JJWT algorithm identifier
     * @return the generated key
     * @throws Exception if random or key generation fails
     */
    Key getKey(String secret, String algorithm) throws Exception {
        SecureRandom secureRandom = getSecureRandom();
        secureRandom.setSeed(secret.getBytes());

        return getKey(secret,algorithm,secureRandom);
    }

    /**
     * Generates a symmetric or encryption {@link Key} seeded from the given secret,
     * using the specified random algorithm.
     *
     * @param secret          the issuer passphrase used as the {@link SecureRandom} seed
     * @param algorithm       the JJWT algorithm identifier
     * @param randomAlgorithm the {@code SecureRandom} algorithm name, e.g. {@code SHA1PRNG}
     * @return the generated key
     * @throws Exception if random or key generation fails
     */
    Key getKey(String secret, String algorithm, String randomAlgorithm) throws Exception {
        SecureRandom secureRandom = getSecureRandom(randomAlgorithm);
        secureRandom.setSeed(secret.getBytes());

        return getKey(secret,algorithm,secureRandom);
    }

    /**
     * Generates a symmetric or encryption {@link Key} using the provided {@link SecureRandom} instance.
     *
     * <p>Dispatches on the algorithm string to select the correct JJWT key builder. Supported
     * symmetric algorithms: HS256, HS384, HS512. Supported encryption algorithms: A128CGM,
     * A192CGM, A256CGM, A128CBC_HS256, A192CBC_HS384, A256CBC_HS512. Also supports the
     * {@code password} pseudo-algorithm. Falls back to HS256 for unrecognised values.</p>
     *
     * @param secret       the issuer passphrase (used for the {@code password} case)
     * @param algorithm    the JJWT algorithm identifier
     * @param secureRandom the seeded {@link SecureRandom} to use for key generation
     * @return the generated key
     */
    Key getKey(String secret, String algorithm, SecureRandom secureRandom) {
        Key key;
        switch (algorithm) {
            case "HS256":
                key = Jwts.SIG.HS256.key().random(secureRandom).build();
                break ;
            case "HS384":
                key = Jwts.SIG.HS384.key().random(secureRandom).build();
                break ;
            case "HS512":
                key = Jwts.SIG.HS256.key().random(secureRandom).build();
                break ;
            case "A128CGM":
                key = Jwts.ENC.A128GCM.key().random(secureRandom).build();
                break ;
            case "A192CGM":
                key = Jwts.ENC.A192GCM.key().random(secureRandom).build();
                break ;
            case "A256CGM":
                key = Jwts.ENC.A256GCM.key().random(secureRandom).build();
                break ;
            case "A128CBC_HS256":
                key = Jwts.ENC.A128CBC_HS256.key().random(secureRandom).build();
                break ;
            case "A192CBC_HS384":
                key = Jwts.ENC.A192CBC_HS384.key().random(secureRandom).build();
                break ;
            case "A256CBC_HS512":
                key = Jwts.ENC.A256CBC_HS512.key().random(secureRandom).build();
                break ;
            case "password":
                key = Keys.password(secret.toCharArray());
                break ;
            default:
                key = Jwts.SIG.HS256.key().random(secureRandom).build();
                break;
        }
        return key;
    }

    /**
     * Generates an asymmetric {@link KeyPair} seeded from the given secret,
     * using the default {@code SHA1PRNG} random algorithm.
     *
     * @param secret    the issuer passphrase used as the {@link SecureRandom} seed
     * @param algorithm the JJWT algorithm identifier (e.g. {@code RS256}, {@code ES512})
     * @return the generated key pair
     * @throws Exception if random or key pair generation fails
     */
    KeyPair getKeyPair(String secret, String algorithm) throws Exception {
        SecureRandom secureRandom = getSecureRandom();
        secureRandom.setSeed(secret.getBytes());

        return getKeyPair(secret,algorithm,secureRandom);
    }

    /**
     * Generates an asymmetric {@link KeyPair} seeded from the given secret,
     * using the specified random algorithm.
     *
     * @param secret          the issuer passphrase used as the {@link SecureRandom} seed
     * @param algorithm       the JJWT algorithm identifier
     * @param randomAlgorithm the {@code SecureRandom} algorithm name, e.g. {@code SHA1PRNG}
     * @return the generated key pair
     * @throws Exception if random or key pair generation fails
     */
    KeyPair getKeyPair(String secret, String algorithm, String randomAlgorithm) throws Exception {
        SecureRandom secureRandom = getSecureRandom(randomAlgorithm);
        secureRandom.setSeed(secret.getBytes());

        return getKeyPair(secret,algorithm,secureRandom);
    }

    /**
     * Generates an asymmetric {@link KeyPair} using the provided {@link SecureRandom} instance.
     *
     * <p>Dispatches on the algorithm string to select the correct JJWT key-pair builder.
     * Supported RSA algorithms: RS256, RS384, RS512. Supported RSA-PSS algorithms: PS256,
     * PS384, PS512. Supported Elliptic Curve algorithms: ES256, ES384, ES512. Falls back to
     * RS256 for unrecognised values.</p>
     *
     * @param secret       the issuer passphrase (unused for key generation but kept for API symmetry)
     * @param algorithm    the JJWT algorithm identifier
     * @param secureRandom the seeded {@link SecureRandom} to use for key pair generation
     * @return the generated key pair
     */
    KeyPair getKeyPair(String secret, String algorithm, SecureRandom secureRandom) {

        KeyPair keyPair;

        switch (algorithm) {
            case "RS256":
                keyPair = Jwts.SIG.RS256.keyPair().random(secureRandom).build();
                break ;
            case "RS384":
                keyPair = Jwts.SIG.RS384.keyPair().random(secureRandom).build();
                break ;
            case "RS512":
                keyPair = Jwts.SIG.RS512.keyPair().random(secureRandom).build();
                break ;
            case "PS256":
                keyPair = Jwts.SIG.PS256.keyPair().random(secureRandom).build();
                break ;
            case "PS384":
                keyPair = Jwts.SIG.PS384.keyPair().random(secureRandom).build();
                break ;
            case "PS512":
                keyPair = Jwts.SIG.PS512.keyPair().random(secureRandom).build();
                break ;
            case "ES256":
                keyPair = Jwts.SIG.ES256.keyPair().random(secureRandom).build();
                break ;
            case "ES384":
                keyPair = Jwts.SIG.ES384.keyPair().random(secureRandom).build();
                break ;
            case "ES512":
                keyPair = Jwts.SIG.ES512.keyPair().random(secureRandom).build();
                break ;
            default:
                keyPair = Jwts.SIG.RS256.keyPair().random(secureRandom).build();
                break;
        }

        return keyPair;
    }

    /**
     * Encodes a {@link KeyPair} as a multi-block PEM string containing the private and public keys.
     *
     * @param keypair the key pair to encode
     * @return a PEM string with a {@code PRIVATE KEY} block followed by a {@code PUBLIC KEY} block
     * @throws Exception if PEM encoding fails
     */
    String toPEMString (KeyPair keypair) throws Exception {
        return toPEMString(keypair.getPrivate(), "PRIVATE KEY")+"\n"+toPEMString(keypair.getPrivate(), "PUBLIC KEY");
    }

    /**
     * Encodes a single {@link Key} as a PEM-formatted string with the given label.
     *
     * @param key   the key whose encoded bytes are to be wrapped
     * @param label the PEM label, e.g. {@code PRIVATE KEY} or {@code PUBLIC KEY}
     * @return the PEM-encoded string
     * @throws Exception if PEM encoding or I/O fails
     */
    String toPEMString(Key key, String label)  throws Exception {
        PemObject pemObject = new PemObject(label, key.getEncoded());

        ByteArrayOutputStream byteStream = new ByteArrayOutputStream();
        PemWriter pemWriter = new PemWriter(new OutputStreamWriter(byteStream));
        pemWriter.writeObject(pemObject);
        pemWriter.close();
        return byteStream.toString();
    }
}
