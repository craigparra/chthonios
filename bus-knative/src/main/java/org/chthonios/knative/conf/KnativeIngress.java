package org.chthonios.knative.conf;

import org.springframework.stereotype.Component;

import java.security.MessageDigest;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Grants apply to one sender/source pair, never to the sender's local authority. */
@Component
public class KnativeIngress {
    private final KnativeProperties.Receiver receiver;

    /** Creates the check from the receiver's grants. */
    public KnativeIngress(KnativeProperties properties) {
        this.receiver = properties.receiver();
    }

    /** Returns whether a credential may send events from a source. The comparison takes constant time. */
    public boolean verify(String credential, String source) {
        if (!receiver.enabled() || credential == null || credential.isBlank()) return false;
        byte[] presented = credential.getBytes(UTF_8);
        return receiver.grants().stream().anyMatch(grant -> grant.source().equals(source)
                && MessageDigest.isEqual(grant.authorization().getBytes(UTF_8), presented));
    }
}
