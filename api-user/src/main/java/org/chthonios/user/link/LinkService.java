package org.chthonios.user.link;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import org.chthonios.user.store.LinkConflictException;
import org.chthonios.user.store.LinkRecord;
import org.chthonios.user.store.LinkStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.NoSuchElementException;

/**
 * Asserts, suspends and revokes links, confined to one realm. The subject must be in the realm's current snapshot,
 * and a link stores the subject's source-qualified anchor ({@code <source instance>:<anchor>}) at the time it was
 * verified. Every read passes each link through the {@link ReuseGuard}.
 *
 * <p>Errors: a subject or instance the realm does not know, or a link that is not stored, is
 * {@link NoSuchElementException}; a request the rules
 * refuse is {@link IllegalArgumentException}; an external ID held by another subject is {@link LinkConflictException};
 * a realm with no snapshot yet, or an identity provider that could not be asked, is
 * {@link ServiceUnavailableException}.</p>
 */
@Service
public class LinkService {
    private static final String VERIFIED = "verified";

    private final LinkStore store;
    private final LinkCatalog catalog;
    private final DirectoryService directory;
    private final ReuseGuard guard;
    private final Clock clock;

    /** Creates the service over the link store, with the guard against reused usernames. */
    public LinkService(LinkStore store, LinkCatalog catalog, DirectoryService directory, ReuseGuard guard,
                       @Qualifier("userClock") Clock clock) {
        this.store = store;
        this.catalog = catalog;
        this.directory = directory;
        this.guard = guard;
        this.clock = clock;
    }

    /**
     * An administrator links the subject to the external account, or re-verifies the subject's link under its
     * current anchor. For {@code owner}, the subject is a service or privileged account and the external ID a person
     * of the same realm. The stored external ID is the instance's {@link LinkProvider#canonical} form; for
     * {@code owner}, the person's subject as the directory spells it.
     */
    public LinkRecord assertLink(String realm, String subject, String instance, String externalId, String actor)
            throws ServiceUnavailableException {
        require(externalId);
        require(actor);
        var provider = provider(realm, instance);
        if (!provider.methods().contains(LinkMethod.ADMIN)) {
            throw new IllegalArgumentException("Link instance does not accept administrator links");
        }
        var external = provider.canonical(externalId);
        var snapshot = snapshot(realm);
        var principal = principal(snapshot, subject);
        String externalAnchor = null;
        if (OwnerProvider.NAME.equals(instance)) {
            if (principal.kind() == PrincipalKind.PERSON) {
                throw new IllegalArgumentException("Only service and privileged accounts have owners");
            }
            var person = snapshot.principal(external).filter(p -> p.kind() == PrincipalKind.PERSON)
                    .orElseThrow(() -> new IllegalArgumentException("An owner must be a person in the realm"));
            external = person.subject();
            externalAnchor = anchor(snapshot, person);
        }
        return store.put(new LinkRecord(realm, principal.subject(), anchor(snapshot, principal), instance, external,
                "admin", VERIFIED, clock.instant(), actor, externalAnchor), actor);
    }

    /**
     * Suspends the subject's verified or suspended link, whether or not the subject is still in the directory. A
     * revoked link cannot be suspended.
     */
    public LinkRecord suspend(String realm, String subject, String instance, String actor)
            throws ServiceUnavailableException {
        var link = stored(realm, subject, instance, actor);
        if ("revoked".equals(link.status())) throw new IllegalArgumentException("The link is revoked");
        return change(link, "suspended", actor);
    }

    /**
     * Revokes the subject's link, which frees its external ID for another subject. Works for a subject who has left
     * the directory, so that leavers' links can be revoked.
     */
    public LinkRecord revoke(String realm, String subject, String instance, String actor)
            throws ServiceUnavailableException {
        return change(stored(realm, subject, instance, actor), "revoked", actor);
    }

    /**
     * The subject's stored links, each checked against the current directory. A subject who has left the directory
     * keeps their stored links, and the guard suspends the verified ones.
     */
    public List<LinkRecord> links(String realm, String subject) throws ServiceUnavailableException {
        var snapshot = snapshot(realm);
        require(subject);
        return store.find(realm, subject).stream().map(link -> guard.check(link, snapshot)).toList();
    }

    /**
     * The subject's current source-qualified anchor, which a connect flow records when it starts and hands back to
     * {@link #linkOAuth}.
     */
    public String anchor(String realm, String subject) throws ServiceUnavailableException {
        var snapshot = snapshot(realm);
        return anchor(snapshot, principal(snapshot, subject));
    }

    /**
     * Stores a link the subject proved through the instance's OAuth flow. {@code anchor} is the subject's anchor when
     * the flow started; if the username has since passed to someone else, nothing is stored. The stored external ID
     * is the instance's {@link LinkProvider#canonical} form.
     */
    public LinkRecord linkOAuth(String realm, String subject, String anchor, String instance, String externalId)
            throws ServiceUnavailableException {
        require(externalId);
        var provider = provider(realm, instance);
        if (!provider.methods().contains(LinkMethod.OAUTH)) {
            throw new IllegalArgumentException("Link instance does not accept OAuth links");
        }
        var external = provider.canonical(externalId);
        var snapshot = snapshot(realm);
        var principal = principal(snapshot, subject);
        var current = anchor(snapshot, principal);
        if (!current.equals(anchor)) throw new IllegalArgumentException("The subject changed during the connect");
        return store.put(new LinkRecord(realm, principal.subject(), current, instance, external, "oauth", VERIFIED,
                clock.instant(), null, null), principal.subject());
    }

    /**
     * The subject links their own account that the identity provider vouches for at the instance. {@code subject} is
     * spelt as the caller's token names it.
     *
     * @throws NoVouchedIdentityException the identity provider vouches for no account there
     */
    public LinkRecord linkAttribute(String realm, String subject, String instance) throws ServiceUnavailableException {
        var provider = provider(realm, instance);
        if (!provider.methods().contains(LinkMethod.ATTRIBUTE)) {
            throw new IllegalArgumentException("Link instance does not accept attribute links");
        }
        var snapshot = snapshot(realm);
        var principal = principal(snapshot, subject);
        String external;
        try {
            external = provider.canonical(provider.attribute(realm, subject)
                    .orElseThrow(NoVouchedIdentityException::new));
        } catch (LinkUnavailableException | IllegalArgumentException unusable) {
            // An ID the instance refuses came from the identity provider, not from the caller.
            throw new ServiceUnavailableException();
        }
        return store.put(new LinkRecord(realm, principal.subject(), anchor(snapshot, principal), instance, external,
                "attribute", VERIFIED, clock.instant(), principal.subject(), null), principal.subject());
    }

    private LinkRecord stored(String realm, String subject, String instance, String actor)
            throws ServiceUnavailableException {
        require(actor);
        require(subject);
        provider(realm, instance);
        snapshot(realm);
        return store.find(realm, subject, instance).orElseThrow(() -> new NoSuchElementException("No such link"));
    }

    private LinkRecord change(LinkRecord link, String status, String actor) {
        if (!store.status(link.realm(), link.subject(), link.instance(), status, actor)) {
            throw new NoSuchElementException("No such link");
        }
        return new LinkRecord(link.realm(), link.subject(), link.anchor(), link.instance(), link.externalId(),
                link.method(), status, link.verifiedAt(), link.assertedBy(), link.externalAnchor());
    }

    private LinkProvider provider(String realm, String instance) {
        if (instance == null) throw new IllegalArgumentException("Missing link instance");
        return catalog.instance(realm, instance).orElseThrow(() -> new NoSuchElementException("Unknown link instance"));
    }

    private DirectorySnapshot snapshot(String realm) throws ServiceUnavailableException {
        var snapshot = directory.snapshot(realm);
        if (snapshot.isEmpty()) throw new ServiceUnavailableException();
        return snapshot.get();
    }

    private static SourcePrincipal principal(DirectorySnapshot snapshot, String subject) {
        return snapshot.principal(subject).orElseThrow(() -> new NoSuchElementException("Unknown directory subject"));
    }

    private static String anchor(DirectorySnapshot snapshot, SourcePrincipal principal) {
        return ReuseGuard.anchor(snapshot, principal.subject())
                .orElseThrow(() -> new IllegalStateException("The snapshot does not name the subject's source"));
    }

    private static void require(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing link value");
    }
}
