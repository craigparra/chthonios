package org.chthonios.user.profile;

import jakarta.annotation.PreDestroy;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.user.LinkMatch;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.SectionResult;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.user.conf.LinkCatalog;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.link.OwnerProvider;
import org.chthonios.user.profile.ProfileSection.Viewer;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.store.LinkRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Assembles a subject's profile from independent sections: the shipped sections and one {@link LinkSection} per link
 * instance of the realm. Each applicable section runs on its own virtual thread and gets its own deadline from when it
 * starts. Sections load within the service-wide {@link SectionLimiter}; a section that cannot start within its deadline
 * reports {@code unknown}. A section that times out reports {@code unknown}; one that throws or
 * returns null reports {@code failed}. Reasons are fixed codes: a section's exception is never logged or copied,
 * because directory exceptions carry DNs and hosts and provider exceptions may carry external IDs.
 */
@Service
public class ProfileService {
    private static final Logger LOG = LoggerFactory.getLogger(ProfileService.class);

    private final DirectoryService directory;
    private final List<ProfileSection> sections;
    private final LinkService links;
    private final LinkCatalog catalog;
    private final SectionLimiter limiter;
    private final boolean ownsLimiter;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** Creates the service from the installed profile sections. */
    @Autowired
    public ProfileService(DirectoryService directory, List<ProfileSection> sections, LinkService links,
                          LinkCatalog catalog, SectionLimiter limiter) {
        this(directory, sections, links, catalog, limiter, false);
    }

    /** A profile service with a limiter of its own, shared with nothing else. */
    public ProfileService(DirectoryService directory, List<ProfileSection> sections, LinkService links,
                          LinkCatalog catalog, int concurrency, Duration timeout) {
        this(directory, sections, links, catalog, new SectionLimiter(concurrency, timeout), true);
    }

    private ProfileService(DirectoryService directory, List<ProfileSection> sections, LinkService links,
                           LinkCatalog catalog, SectionLimiter limiter, boolean ownsLimiter) {
        this.directory = directory;
        this.sections = List.copyOf(sections);
        this.links = links;
        this.catalog = catalog;
        this.limiter = limiter;
        this.ownsLimiter = ownsLimiter;
    }

    /** Stops the workers, and the limiter if this service created it. */
    @PreDestroy
    void close() {
        executor.shutdownNow();
        if (ownsLimiter) limiter.close();
    }

    /**
     * The subject's profile as the subject sees it, or, when {@code full}, as a {@code user:profile} holder does.
     *
     * @see #profile(String, String, Viewer)
     */
    public Optional<UserProfile> profile(String realm, String subject, boolean full) {
        return profile(realm, subject, new Viewer(subject, full));
    }

    /**
     * The subject's profile for the viewer, or empty when the realm's snapshot does not know the subject. Subjects
     * match case-insensitively; the profile carries the snapshot's spelling. Unverified matches appear only for a
     * full viewer.
     *
     * @throws IllegalArgumentException if the realm is not configured
     */
    public Optional<UserProfile> profile(String realm, String subject, Viewer viewer) {
        var snapshot = directory.snapshot(realm).orElse(null);
        if (snapshot == null || subject == null) return Optional.empty();
        var principal = snapshot.principal(subject).orElse(null);
        if (principal == null) return Optional.empty();
        var card = principal.kind() == PrincipalKind.PERSON ? directory.card(realm, principal.subject()).orElse(null)
                : null;
        var stored = stored(realm, principal.subject());
        var linkSections = new ArrayList<LinkSection>();
        for (var provider : catalog.instances(realm)) {
            linkSections.add(new LinkSection(provider, stored == null ? null : stored.get(provider.name()),
                    stored != null));
        }
        var all = new ArrayList<ProfileSection>(sections);
        all.addAll(linkSections);
        all.sort(Comparator.comparing(ProfileSection::name));
        var outcomes = outcomes(realm, principal, viewer, all);

        var views = new ArrayList<LinkView>();
        var matches = new ArrayList<LinkMatch>();
        LinkView owner = null;
        for (var section : linkSections) {
            var outcome = outcomes.get(section);
            var body = outcome != null && "ok".equals(outcome.status()) ? outcome.body() : null;
            var link = stored == null ? null : stored.get(section.name());
            if (link != null) {
                var view = new LinkView(link.instance(), link.method(), link.status(), link.verifiedAt(),
                        body == null ? null : body.get(LinkSection.SUMMARY));
                if (OwnerProvider.NAME.equals(link.instance())) owner = view;
                else views.add(view);
            }
            if (body != null && viewer.full() && body.has(LinkSection.UNVERIFIED)) {
                for (var match : body.get(LinkSection.UNVERIFIED)) {
                    matches.add(new LinkMatch(section.name(), match.get("externalId").stringValue(),
                            match.get(LinkSection.SUMMARY)));
                }
            }
        }
        var results = all.stream().map(outcomes::get).filter(o -> o != null)
                .map(o -> new SectionResult(o.name(), o.status(), o.error(), o.body())).toList();
        return Optional.of(new UserProfile(principal.subject(), principal.kind().name().toLowerCase(Locale.ROOT), card,
                snapshot.groupsOf(principal.subject()), results, views, matches, owner, snapshot.takenAt(),
                directory.stale(realm)));
    }

    /**
     * The subject's unrevoked links by instance, or null when they cannot be read. A link verified under another
     * anchor belonged to an earlier holder of the username and is left out: the subject never sees it.
     */
    private Map<String, LinkRecord> stored(String realm, String subject) {
        try {
            var anchor = links.anchor(realm, subject);
            var byInstance = new HashMap<String, LinkRecord>();
            for (var link : links.links(realm, subject)) {
                if (!"revoked".equals(link.status()) && anchor.equals(link.anchor())) {
                    byInstance.put(link.instance(), link);
                }
            }
            return byInstance;
        } catch (ServiceUnavailableException | RuntimeException unreadable) {
            // Fixed text: the cause could quote a subject, an anchor or the store's SQL.
            LOG.warn("Linked accounts could not be read for a profile ({})", unreadable.getClass().getSimpleName());
            return null;
        }
    }

    /** Runs every section that applies to the principal. Bodies stay with the outcomes. */
    private Map<ProfileSection, SectionOutcome> outcomes(String realm, SourcePrincipal principal, Viewer viewer,
                                                         List<ProfileSection> all) {
        var pending = new ArrayList<Pending>();
        for (var section : all) {
            if (!section.applies(principal)) continue;
            pending.add(new Pending(section, executor.submit(() -> run(section, realm, principal, viewer))));
        }
        var outcomes = new IdentityHashMap<ProfileSection, SectionOutcome>(pending.size());
        for (var p : pending) {
            var name = p.section().name();
            try {
                outcomes.put(p.section(), p.result().get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                p.result().cancel(true);
                outcomes.put(p.section(), failed(name, "interrupted"));
            } catch (ExecutionException | CancellationException e) {
                outcomes.put(p.section(), failed(name, "error"));
            }
        }
        return outcomes;
    }

    private record Pending(ProfileSection section, Future<SectionOutcome> result) {}

    private SectionOutcome run(ProfileSection section, String realm, SourcePrincipal principal, Viewer viewer) {
        var name = section.name();
        var result = limiter.call(() -> section.load(realm, principal, viewer));
        return switch (result.status()) {
            case OK -> result.value() == null ? failed(name, "empty")
                    : new SectionOutcome(name, "ok", result.value(), null);
            case BUSY -> new SectionOutcome(name, "unknown", null, "busy");
            case TIMEOUT -> new SectionOutcome(name, "unknown", null, "timeout");
            case INTERRUPTED -> failed(name, "interrupted");
            case FAILED -> result.failure() instanceof ProfileSection.Unknown unknown
                    ? new SectionOutcome(name, "unknown", null, unknown.code()) : failed(name, "error");
        };
    }

    private static SectionOutcome failed(String name, String error) {
        return new SectionOutcome(name, "failed", null, error);
    }
}
