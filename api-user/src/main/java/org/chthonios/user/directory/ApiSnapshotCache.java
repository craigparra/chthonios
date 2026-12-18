package org.chthonios.user.directory;

import org.chthonios.cache.sdk.Cache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import java.time.Duration;
import java.util.Optional;

/** Keeps snapshots in the encrypted {@code user-directory} namespace of api-cache, keyed by realm. */
@Component
class ApiSnapshotCache implements SnapshotCache {
    private static final Logger LOG = LoggerFactory.getLogger(ApiSnapshotCache.class);
    static final String NAMESPACE = "user-directory";

    private final Cache cache;
    private final String secret;
    private final String salt;
    private final String iterations;

    ApiSnapshotCache(Cache cache,
                     @Value("${chthonios.service.user.cache.secret}") String secret,
                     @Value("${chthonios.service.user.cache.salt}") String salt,
                     @Value("${chthonios.service.user.cache.iterations}") String iterations) {
        this.cache = cache;
        this.secret = secret;
        this.salt = salt;
        this.iterations = iterations;
    }

    @Override
    public Optional<DirectorySnapshot> get(String realm) {
        try {
            return Optional.ofNullable(cache.get(NAMESPACE, secret, salt, iterations, realm,
                    new TypeReference<DirectorySnapshot>() {}).getBody());
        } catch (Exception failure) {
            LOG.warn("Directory snapshot cache read failed");
            return Optional.empty();
        }
    }

    @Override
    public void put(String realm, DirectorySnapshot snapshot, Duration ttl) {
        try {
            cache.put(NAMESPACE, secret, salt, iterations, realm, snapshot, String.valueOf(ttl.toSeconds()),
                    new TypeReference<DirectorySnapshot>() {});
        } catch (Exception failure) {
            LOG.warn("Directory snapshot cache write failed");
        }
    }
}
