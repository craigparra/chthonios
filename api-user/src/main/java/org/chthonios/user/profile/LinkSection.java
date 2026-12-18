package org.chthonios.user.profile;

import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.store.LinkRecord;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * One link instance of the realm in one subject's profile, named after the instance. The body carries
 * {@code summary}, the provider's summary of the subject's verified link, and, for a full viewer only,
 * {@code unverified}: the provider's matches as {@code externalId} and {@code summary}, which are never stored. A
 * suspended link's account is never fetched, since its username may now belong to someone else.
 *
 * <p>The {@code owner} instance applies only to service and privileged accounts and offers no matches. A provider
 * that refuses or throws fails the section and changes nothing stored; its exception is not kept.</p>
 */
final class LinkSection implements ProfileSection {
    static final String SUMMARY = "summary";
    static final String UNVERIFIED = "unverified";

    private final LinkProvider provider;
    private final LinkRecord link;
    private final boolean readable;

    /**
     * @param link     the subject's unrevoked link at this instance, or null when there is none
     * @param readable false when the subject's links could not be read, which fails the section
     */
    LinkSection(LinkProvider provider, LinkRecord link, boolean readable) {
        this.provider = provider;
        this.link = link;
        this.readable = readable;
    }

    private boolean owner() {
        return provider instanceof OwnerProvider;
    }

    @Override public String name() { return provider.name(); }

    @Override public boolean applies(SourcePrincipal principal) {
        return !owner() || principal.kind() != PrincipalKind.PERSON;
    }

    @Override public JsonNode load(String realm, SourcePrincipal principal, Viewer viewer) {
        if (!readable) throw new IllegalStateException("Links unavailable");
        try {
            var body = JsonNodeFactory.instance.objectNode();
            boolean verified = link != null && "verified".equals(link.status());
            if (verified) body.set(SUMMARY, summary(realm, link.externalId()));
            if (viewer.full() && !owner()) {
                var matches = body.putArray(UNVERIFIED);
                for (var candidate : provider.match(principal)) {
                    if (verified && candidate.externalId().equals(link.externalId())) continue;
                    matches.addObject().put("externalId", candidate.externalId())
                            .set(SUMMARY, candidate.summary());
                }
            }
            return body;
        } catch (LinkUnavailableException unavailable) {
            throw new IllegalStateException("Link provider unavailable");
        }
    }

    private JsonNode summary(String realm, String externalId) throws LinkUnavailableException {
        var summary = provider instanceof OwnerProvider owner ? owner.summary(realm, externalId)
                : provider.summary(externalId);
        if (summary == null) throw new LinkUnavailableException("Empty summary");
        return summary;
    }
}
