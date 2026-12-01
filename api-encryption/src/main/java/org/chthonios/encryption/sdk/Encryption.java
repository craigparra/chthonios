package org.chthonios.encryption.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.ENCRYPTION_QUEUE_URI_SDK;

/**
 * Client side SDK class for the {@link org.chthonios.encryption.bus.EncryptionRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Encryption extends AbstractClient {

    @Value(ENCRYPTION_QUEUE_URI_SDK) private String uri;

    /**
     * Encrypts the given content using the supplied passphrase and optional algorithm.
     *
     * @param content    the plain-text content to encrypt
     * @param passphrase the passphrase used for encryption
     * @param algorithm  the optional PBE algorithm name; when {@code null} the service default is used
     * @return a {@link RemoteExchange} whose body is the Base64-encoded encrypted value
     * @throws Exception if the bus call fails or an unsupported algorithm is specified
     */
    public RemoteExchange<String> encrypt (String content, String passphrase, String algorithm) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>(content);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_ALGORITHM, algorithm);
        remoteExchange.setHeader(ENCRYPTION_OPERATION, ENCRYPTION_OPERATION_ENCRYPT);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Decrypts the given Base64-encoded content using the supplied passphrase and optional algorithm.
     *
     * @param content    the Base64-encoded encrypted content to decrypt
     * @param passphrase the passphrase used for decryption
     * @param algorithm  the optional PBE algorithm name; when {@code null} the service default is used
     * @return a {@link RemoteExchange} whose body is the decrypted plain-text value
     * @throws Exception if the bus call fails, an incorrect passphrase is supplied, or an unsupported algorithm is specified
     */
    public RemoteExchange<String> decrypt (String content, String passphrase, String algorithm) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>(content);
        remoteExchange.setHeader(ENCRYPTION_PASSPHRASE, passphrase);
        remoteExchange.setHeader(ENCRYPTION_ALGORITHM, algorithm);
        remoteExchange.setHeader(ENCRYPTION_OPERATION, ENCRYPTION_OPERATION_DECRYPT);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Produces a one-way digest of the given content using the supplied salt, iterations, and optional algorithm.
     *
     * @param content    the content to digest
     * @param salt       the salt value for the digest
     * @param iterations the number of digest iterations as a string
     * @param algorithm  the optional digest algorithm name; when {@code null} the service default is used
     * @return a {@link RemoteExchange} whose body is the Base64-encoded digest value
     * @throws Exception if the bus call fails or an unsupported algorithm is specified
     */
    public RemoteExchange<String> digest (String content, String salt, String iterations, String algorithm) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<String>(content);
        remoteExchange.setHeader(ENCRYPTION_SALT, salt);
        remoteExchange.setHeader(ENCRYPTION_ITERATIONS, iterations);
        remoteExchange.setHeader(ENCRYPTION_ALGORITHM, algorithm);
        remoteExchange.setHeader(ENCRYPTION_OPERATION, ENCRYPTION_OPERATION_DIGEST);
        return request(remoteExchange, new RemoteExchange<String>(), new TypeReference<String>() {
        });
    }

    /**
     * Returns all supported encryption (PBE) and digest algorithms available in the service.
     *
     * @return a {@link RemoteExchange} whose body is a map with {@code "encrypt"} and {@code "digest"} keys,
     *         each containing a list of supported algorithm names
     * @throws Exception if the bus call fails
     */
    public RemoteExchange<Map<String, List<String>>> algorithms () throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<Object>();
        remoteExchange.setHeader(ENCRYPTION_OPERATION, ENCRYPTION_OPERATION_ALGORITHMS);
        return request(remoteExchange, new RemoteExchange<Map<String, List<String>>>(), new TypeReference<Map<String, List<String>>>() {
        });
    }

    /**
     * {@inheritDoc}
     */
    protected String getRemoteUri() {
        return this.uri;
    }
}
