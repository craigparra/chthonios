package org.chthonios.user.resolve;

import jakarta.annotation.PreDestroy;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.Addresses;
import org.chthonios.core.model.user.GroupChannel;
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.ImTarget;
import org.chthonios.core.model.user.Recipient;
import org.chthonios.core.model.user.Refusal;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.conf.ResolveSettings;
import org.chthonios.user.directory.DirectoryMerger;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.directory.DirectorySnapshot;
import org.chthonios.user.link.GroupLinkService;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.link.ReuseGuard;
import org.chthonios.user.preference.PreferenceService;
import org.chthonios.user.profile.SectionLimiter;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.LinkProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * Resolves the users and groups a notification names into people, group channels and refusals, against the realm's
 * current snapshot. Subjects and group names compare case-insensitively and replies carry the directory's spelling;
 * refusals carry the name as the request gave it.
 *
 * <p>A named user must be a person ({@code not-a-person} otherwise, {@code unknown} if absent). An expanded group
 * becomes its transitive persons, skipping other members silently, unless it has more members than the member limit:
 * then it is refused {@code too-many-members} and adds no one. An unexpanded group becomes its channels, or is refused
 * {@code no-channel}. A group the snapshot lacks is {@code unknown}. Each person appears once: via {@code user} when
 * named, else via the first expanded group in request order that reached them.</p>
 *
 * <p>Addresses: mail and SMS from the directory, the inbox from the subject, and IM from each link verified under
 * the person's current anchor, exactly the links a profile shows, through the provider's {@code address}. Each
 * address call runs within the service-wide {@link SectionLimiter}; all resolves together use at most half its
 * permits. A call that is busy, times out or fails gives no address and is not an error, but marks the recipient
 * {@code imComplete} false. Owner links give none. Preferences are returned as stored, opt-outs included.</p>
 *
 * <p>Errors: a request naming more users and groups than the recipient limit, or resolving to more distinct people,
 * or naming a missing user or group, or the same group twice, is {@link IllegalArgumentException} with a fixed
 * message; a realm with no snapshot yet, or a user database that cannot be read, is
 * {@link ServiceUnavailableException}. Addresses, subjects, targets and external IDs are never logged
 * or put in a message.</p>
 */
@Service
@EnableConfigurationProperties(ResolveSettings.class)
public class ResolveService {
    private static final String IM = "im";

    private final DirectoryService directory;
    private final LinkService links;
    private final GroupLinkService groupLinks;
    private final PreferenceService preferences;
    private final LinkCatalog catalog;
    private final SectionLimiter limiter;
    private final ResolveSettings settings;
    /** Half the shared limit, rounded up, across all resolves at once, so that profiles loading meanwhile keep permits. */
    private final Semaphore gate;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** Creates the service from the directory, links and preferences. */
    public ResolveService(DirectoryService directory, LinkService links, GroupLinkService groupLinks,
                          PreferenceService preferences, LinkCatalog catalog, SectionLimiter limiter,
                          ResolveSettings settings) {
        this.directory = directory;
        this.links = links;
        this.groupLinks = groupLinks;
        this.preferences = preferences;
        this.catalog = catalog;
        this.limiter = limiter;
        this.settings = settings;
        this.gate = new Semaphore((limiter.concurrency() + 1) / 2);
    }

    /** Stops the workers. */
    @PreDestroy
    void close() {
        executor.shutdownNow();
    }

    private record Chosen(SourcePrincipal principal, String via) {}

    /** Returns where to reach each user and group, and who was refused. Fails when the realm has no snapshot. */
    public ResolveReply resolve(String realm, ResolveRequest request) throws ServiceUnavailableException {
        validate(request);
        var snapshot = directory.snapshot(realm).orElseThrow(ServiceUnavailableException::new);
        var chosen = new LinkedHashMap<String, Chosen>();
        var channels = new ArrayList<GroupChannel>();
        var refused = new ArrayList<Refusal>();

        var users = new HashSet<String>();
        for (var name : request.users()) {
            if (!users.add(DirectoryMerger.key(name))) continue;
            var principal = snapshot.principal(name);
            if (principal.isEmpty()) refused.add(new Refusal(name, Refusal.UNKNOWN));
            else if (principal.get().kind() != PrincipalKind.PERSON) refused.add(new Refusal(name, Refusal.NOT_A_PERSON));
            else chosen.putIfAbsent(DirectoryMerger.key(name), new Chosen(principal.get(), "user"));
        }

        var groups = new HashMap<String, SourceGroup>();
        snapshot.groups().values().forEach(g -> groups.putIfAbsent(DirectoryMerger.key(g.name()), g));
        for (var selector : request.groups()) {
            var group = Optional.ofNullable(groups.get(DirectoryMerger.key(selector.name())));
            if (group.isEmpty()) {
                refused.add(new Refusal(selector.name(), Refusal.UNKNOWN));
            } else if (selector.expand()) {
                expand(snapshot, group.get(), selector.name(), chosen, refused);
            } else {
                var found = unavailableOnStoreFailure(() -> groupLinks.channels(realm, group.get().name()));
                if (found.isEmpty()) refused.add(new Refusal(selector.name(), Refusal.NO_CHANNEL));
                channels.addAll(found);
            }
        }
        if (chosen.size() > settings.maxRecipients()) throw new IllegalArgumentException("Too many recipients");

        var recipients = recipients(realm, snapshot, chosen.values(), request.type());
        return new ResolveReply(recipients, channels, refused, snapshot.takenAt(), directory.stale(snapshot));
    }

    private void expand(DirectorySnapshot snapshot, SourceGroup group, String requested, Map<String, Chosen> chosen,
                        List<Refusal> refused) {
        if (group.members().size() > settings.memberLimit()) {
            refused.add(new Refusal(requested, Refusal.TOO_MANY_MEMBERS));
            return;
        }
        var via = "group:" + group.name();
        group.members().stream().sorted(Comparator.comparing(DirectoryMerger::key)).forEach(member ->
                snapshot.principal(member).filter(p -> p.kind() == PrincipalKind.PERSON).ifPresent(person ->
                        chosen.putIfAbsent(DirectoryMerger.key(person.subject()), new Chosen(person, via))));
    }

    private List<Recipient> recipients(String realm, DirectorySnapshot snapshot, Iterable<Chosen> chosen, String type)
            throws ServiceUnavailableException {
        var instances = catalog.instances(realm).stream().filter(p -> !(p instanceof OwnerProvider)).toList();
        var lookups = new ArrayList<Lookups>();
        for (var person : chosen) {
            var verified = verified(realm, snapshot, person.principal().subject());
            var addresses = new ArrayList<Future<Answer>>();
            for (var provider : instances) {
                var externalId = verified.get(provider.name());
                if (externalId == null) continue;
                gate.acquireUninterruptibly();
                addresses.add(executor.submit(() -> {
                    try {
                        return im(provider, externalId);
                    } finally {
                        gate.release();
                    }
                }));
            }
            lookups.add(new Lookups(person, addresses));
        }
        var recipients = new ArrayList<Recipient>(lookups.size());
        for (var lookup : lookups) {
            var subject = lookup.person().principal().subject();
            var im = new ArrayList<ImTarget>();
            boolean complete = true;
            for (var address : lookup.addresses()) {
                var answer = collect(address);
                complete &= answer.answered();
                answer.target().ifPresent(im::add);
            }
            var principal = lookup.person().principal();
            var addresses = new Addresses(present(principal.email()), present(principal.mobile()), im,
                    List.of("user:" + subject));
            recipients.add(new Recipient(subject, lookup.person().via(), addresses, preference(realm, subject, type),
                    complete));
        }
        return recipients;
    }

    private record Lookups(Chosen person, List<Future<Answer>> addresses) {}

    /** An IM lookup's outcome: answered when the provider gave an address or a definite none. */
    private record Answer(Optional<ImTarget> target, boolean answered) {
        static final Answer UNANSWERED = new Answer(Optional.empty(), false);
    }

    /** The subject's links verified under the current anchor, by instance: what the subject's profile shows. */
    private Map<String, String> verified(String realm, DirectorySnapshot snapshot, String subject)
            throws ServiceUnavailableException {
        var anchor = ReuseGuard.anchor(snapshot, subject).orElse(null);
        var verified = new HashMap<String, String>();
        if (anchor == null) return verified;
        for (var link : unavailableOnStoreFailure(() -> links.links(realm, subject))) {
            if ("verified".equals(link.status()) && anchor.equals(link.anchor())
                    && !OwnerProvider.NAME.equals(link.instance())) {
                verified.put(link.instance(), link.externalId());
            }
        }
        return verified;
    }

    private Answer im(LinkProvider provider, String externalId) {
        var result = limiter.call(() -> provider.address(externalId));
        if (result.status() != SectionLimiter.Status.OK || result.value() == null) return Answer.UNANSWERED;
        return new Answer(result.value().filter(address -> IM.equals(address.transport()))
                .map(address -> new ImTarget(address.providerInstance(), address.target())), true);
    }

    private static Answer collect(Future<Answer> address) {
        try {
            return address.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            address.cancel(true);
            return Answer.UNANSWERED;
        } catch (ExecutionException e) {
            return Answer.UNANSWERED;
        }
    }

    private TypePreference preference(String realm, String subject, String type) throws ServiceUnavailableException {
        if (type == null) return null;
        var stored = unavailableOnStoreFailure(() -> preferences.read(realm, subject));
        return preferences.forType(stored, type).orElse(null);
    }

    private interface StoreRead<T> {
        /** Reads a value that may be unavailable. */
        T read() throws ServiceUnavailableException;
    }

    /**
     * Runs a read of the user database, turning a database failure into {@link ServiceUnavailableException} with no
     * message or cause: the cause could quote a subject, an anchor or the store's SQL.
     */
    private static <T> T unavailableOnStoreFailure(StoreRead<T> read) throws ServiceUnavailableException {
        try {
            return read.read();
        } catch (DataAccessException unreadable) {
            throw new ServiceUnavailableException();
        }
    }

    private static List<String> present(String value) {
        return value == null || value.isBlank() ? List.of() : List.of(value);
    }

    private void validate(ResolveRequest request) {
        if (request == null) throw new IllegalArgumentException("Missing resolve request");
        if ((long) request.users().size() + request.groups().size() > settings.maxRecipients()) {
            throw new IllegalArgumentException("Too many recipients");
        }
        for (var user : request.users()) {
            if (user == null || user.isBlank()) throw new IllegalArgumentException("Missing user name");
        }
        var groups = new HashSet<String>();
        for (GroupSelector group : request.groups()) {
            if (group == null || group.name() == null || group.name().isBlank()) {
                throw new IllegalArgumentException("Missing group name");
            }
            if (!groups.add(DirectoryMerger.key(group.name()))) throw new IllegalArgumentException("Duplicate group");
        }
    }
}
