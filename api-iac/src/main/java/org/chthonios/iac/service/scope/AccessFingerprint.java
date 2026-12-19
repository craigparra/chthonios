package org.chthonios.iac.service.scope;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.auth.AuthenticationDetails;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.bus.Headers.*;

/** Private input to the cursor MAC. Credential material is never persisted. */
record AccessFingerprint(String digest) {
    /**
     * Fingerprints the caller's current access, so that a page can tell when it changed. Expired evidence restarts the
     * listing.
     */
    static AccessFingerprint current(UUID epoch, Set<String> groups, ObjectMapper mapper) throws Exception {
        var headers = ThreadLocalState.headers.get();
        var details = headers.get(IAM_AUTH_DETAILS);
        if (details != null && !details.isEmpty()) {
            var caller = mapper.readValue(details, AuthenticationDetails.class);
            Instant now = Instant.now();
            if (caller.expires() <= now.toEpochMilli() ||
                    (caller.evidenceExp() != null && caller.evidenceExp() <= now.getEpochSecond()))
                throw new RestartTraversal();
        }
        // IAM_CRYPTOGRAPH is derived anew by RBAC on every check, not a credential.
        var fields = Arrays.asList(epoch, new TreeSet<>(groups), details, headers.get(IAM_AUTH_SUBJECT),
                headers.get(IAM_REALM), headers.get(IAM_AUTHORIZATION), headers.get(IAM_TOKEN), headers.get(IAM_PASSPHRASE));
        return new AccessFingerprint(HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(fields))));
    }
}
