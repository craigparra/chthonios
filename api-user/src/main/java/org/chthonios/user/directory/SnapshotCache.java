package org.chthonios.user.directory;

import java.time.Duration;
import java.util.Optional;

/** Where replicas share each realm's latest snapshot. Failures read as a miss and a put that did not happen. */
public interface SnapshotCache {
    /** Returns a realm's cached snapshot. */
    Optional<DirectorySnapshot> get(String realm);
    /** Caches a realm's snapshot for a limited time. */
    void put(String realm, DirectorySnapshot snapshot, Duration ttl);
}
