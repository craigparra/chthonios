package org.chthonios.iam.realm.user;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Set;

/**
 * Enforces admission from the selected provider alone, before adding file and database groups.
 *
 * @since 1.0.0
 */
@Component
public final class ProviderAdmission implements MembershipEvidence.Resolver, MembershipEvidence.Check {
    private final ExternalIdentities identities;
    private final Clock clock;

    /**
     * @param identities persisted links and authoritative membership sources
     * @param clock evidence time source
     */
    public ProviderAdmission(ExternalIdentities identities, @Qualifier("iamBrowserClock") Clock clock) {
        this.identities = identities;
        this.clock = clock;
    }

    /**
     * @param user identity from a freshly verified sign-in
     * @return a new evidence reference for the admitted session
     */
    public MembershipEvidence check(LinkedUser user) {
        admitted(user);
        return identities.save(user, clock.instant());
    }

    /**
     * @param realm authenticating realm
     * @param subject canonical account
     * @param version original evidence ID
     * @return unchanged evidence after a fresh check of account status and admission
     * @throws ReauthenticationRequired when the snapshot has expired
     * @throws Denied when the binding or membership is no longer valid
     * @throws SourceUnavailableException on a dependency failure
     */
    public MembershipEvidence recheck(String realm, String subject, String version) {
        return binding(realm, subject, version).evidence();
    }

    /**
     * @param realm authenticating realm
     * @param subject canonical account
     * @param version original sign-in reference
     * @return the verified link and evidence from the same admission check
     */
    public Binding binding(String realm, String subject, String version) {
        var stored = identities.restore(version);
        if (!stored.user().realm().equals(realm) || !stored.user().subject().equals(subject)) {
            throw new Denied();
        }
        fresh(stored.evidence());
        admitted(stored.user());
        fresh(stored.evidence());
        return new Binding(stored.user().id(), stored.evidence());
    }

    /**
     * @param identityId immutable external link
     * @param evidence the provider, version and exclusive expiry for that link
     */
    public record Binding(String identityId, MembershipEvidence evidence) {}

    @Override
    public MembershipEvidence.Resolved resolve(String version) {
        try {
            var stored = identities.restore(version);
            var user = stored.user();
            return new MembershipEvidence.Resolved(user.realm(), user.subject(), stored.evidence(), () -> {
                fresh(stored.evidence());
                return admitted(user);
            });
        } catch (Denied refused) {
            return null;
        }
    }

    private void fresh(MembershipEvidence evidence) {
        if (!clock.instant().isBefore(evidence.validUntil())) {
            throw new ReauthenticationRequired();
        }
    }

    private Set<String> admitted(LinkedUser user) {
        var groups = identities.load(user);
        var policy = user.settings.admission();
        if (!groups.stream().allMatch(ExternalGroups::valid) || policy != null && !policy.allowAll()
                && GroupService.named(groups, policy.allowedGroups()).isEmpty()) {
            throw new Denied();
        }
        return groups;
    }

    /** A definitive refusal, distinct from an unavailable membership source. */
    public static class Denied extends RuntimeException {
        /** Suppresses upstream claims and identifiers. */
        public Denied() {
            super("Provider admission denied");
        }
    }

    /** The browser must obtain new verified claims to continue. */
    public static final class ReauthenticationRequired extends Denied {}
}
