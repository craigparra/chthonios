package org.chthonios.iam.realm.user;

import java.time.Instant;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Membership provenance for one sign-in. A version identifies exactly one immutable evidence record.
 *
 * @param source provider or directory key
 * @param version opaque globally unique reference shared with trusted services
 * @param validUntil exclusive deadline
 * @since 1.0.0
 */
public record MembershipEvidence(String source, String version, Instant validUntil) {

    /** Reject incomplete evidence. */
    public MembershipEvidence {
        if (source == null || source.isBlank() || version == null || version.isBlank() || validUntil == null) {
            throw new IllegalArgumentException("Incomplete membership evidence");
        }
    }

    /** Rechecks admission without consulting the group cache. */
    @FunctionalInterface
    public interface Check {
        /**
         * @param realm expected realm
         * @param subject canonical subject
         * @param version original evidence
         * @return still admitted evidence
         * @throws ProviderAdmission.Denied if eligibility was lost
         */
        MembershipEvidence recheck(String realm, String subject, String version);
    }

    /** Looks up a unique, trusted record. Missing or ambiguous references must never select a local source. */
    @FunctionalInterface
    public interface Resolver {
        /**
         * @param version opaque sign-in reference
         * @return the matching record or null when unknown
         * @throws SourceUnavailableException when the source cannot answer
         */
        Resolved resolve(String version);
    }

    /**
     * @param realm owning realm
     * @param subject canonical account
     * @param evidence the persisted source and deadline
     * @param groups lookup for this source only, invoked on a cache miss
     */
    public record Resolved(String realm, String subject, MembershipEvidence evidence, Supplier<Set<String>> groups) {}
}
