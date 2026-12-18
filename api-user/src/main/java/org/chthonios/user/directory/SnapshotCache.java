package org.chthonios.user.directory;

import java.time.Duration;
import java.util.Optional;

/** Where replicas share each realm's latest snapshot. Failures read as a miss and a put that did not happen. */
public interface SnapshotCache {
    Optional<DirectorySnapshot> get(String realm);
    void put(String realm, DirectorySnapshot snapshot, Duration ttl);
}
