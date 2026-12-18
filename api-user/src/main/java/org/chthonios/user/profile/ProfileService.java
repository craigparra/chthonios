package org.chthonios.user.profile;

import jakarta.annotation.PreDestroy;
import org.chthonios.core.model.user.SectionResult;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourcePrincipal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Assembles a subject's profile from independent sections. Each applicable section runs on its own virtual thread,
 * at most {@code concurrency} at a time per profile, and gets its own deadline from when it starts. A section that
 * times out reports {@code unknown}; one that throws or returns null reports {@code failed}. Reasons are fixed codes:
 * a section's exception is never logged or copied, because directory exceptions carry DNs and hosts.
 */
@Service
public class ProfileService {
    static final String CONCURRENCY = "${chthonios.service.user.profile.concurrency:8}";
    static final String TIMEOUT = "${chthonios.service.user.profile.timeout:PT5S}";

    private final DirectoryService directory;
    private final List<ProfileSection> sections;
    private final int concurrency;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public ProfileService(DirectoryService directory, List<ProfileSection> sections,
                          @Value(CONCURRENCY) int concurrency, @Value(TIMEOUT) String timeout) {
        this(directory, sections, concurrency, Duration.parse(timeout));
    }

    public ProfileService(DirectoryService directory, List<ProfileSection> sections, int concurrency,
                          Duration timeout) {
        if (concurrency < 1) throw new IllegalArgumentException("Invalid profile concurrency");
        if (timeout == null || !timeout.isPositive()) throw new IllegalArgumentException("Invalid profile timeout");
        this.directory = directory;
        this.sections = sections.stream().sorted(Comparator.comparing(ProfileSection::name)).toList();
        this.concurrency = concurrency;
        this.timeout = timeout;
    }

    @PreDestroy
    void close() {
        executor.shutdownNow();
    }

    /**
     * The subject's profile, or empty when the realm's snapshot does not know the subject. Subjects match
     * case-insensitively; the profile carries the snapshot's spelling.
     *
     * @throws IllegalArgumentException if the realm is not configured
     */
    public Optional<UserProfile> profile(String realm, String subject) {
        var snapshot = directory.snapshot(realm).orElse(null);
        if (snapshot == null || subject == null) return Optional.empty();
        var principal = snapshot.principals().values().stream()
                .filter(p -> p.subject().equalsIgnoreCase(subject)).findFirst().orElse(null);
        if (principal == null) return Optional.empty();
        var card = principal.kind() == PrincipalKind.PERSON ? directory.card(realm, principal.subject()).orElse(null)
                : null;
        var results = outcomes(realm, principal).stream()
                .map(o -> new SectionResult(o.name(), o.status(), o.error())).toList();
        return Optional.of(new UserProfile(principal.subject(), principal.kind().name().toLowerCase(Locale.ROOT), card,
                snapshot.groupsOf(principal.subject()), results, snapshot.takenAt(), directory.stale(realm)));
    }

    /** Runs every section that applies to the principal, in name order. Bodies stay with the outcomes. */
    public List<SectionOutcome> outcomes(String realm, SourcePrincipal principal) {
        var permits = new Semaphore(concurrency);
        var pending = new ArrayList<Pending>();
        for (var section : sections) {
            if (!section.applies(principal)) continue;
            pending.add(new Pending(section.name(), executor.submit(() -> run(section, permits, realm, principal))));
        }
        var outcomes = new ArrayList<SectionOutcome>(pending.size());
        for (var p : pending) {
            try {
                outcomes.add(p.result().get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                p.result().cancel(true);
                outcomes.add(failed(p.name(), "interrupted"));
            } catch (ExecutionException | CancellationException e) {
                outcomes.add(failed(p.name(), "error"));
            }
        }
        return outcomes;
    }

    private record Pending(String name, Future<SectionOutcome> result) {}

    private SectionOutcome run(ProfileSection section, Semaphore permits, String realm, SourcePrincipal principal) {
        var name = section.name();
        try {
            permits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return failed(name, "interrupted");
        }
        try {
            var load = executor.submit(() -> section.load(realm, principal));
            try {
                JsonNode body = load.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
                return body == null ? failed(name, "empty") : new SectionOutcome(name, "ok", body, null);
            } catch (TimeoutException e) {
                load.cancel(true);
                return new SectionOutcome(name, "unknown", null, "timeout");
            } catch (InterruptedException e) {
                load.cancel(true);
                Thread.currentThread().interrupt();
                return failed(name, "interrupted");
            } catch (ExecutionException e) {
                return e.getCause() instanceof ProfileSection.Unknown unknown
                        ? new SectionOutcome(name, "unknown", null, unknown.code()) : failed(name, "error");
            }
        } finally {
            permits.release();
        }
    }

    private static SectionOutcome failed(String name, String error) {
        return new SectionOutcome(name, "failed", null, error);
    }
}
