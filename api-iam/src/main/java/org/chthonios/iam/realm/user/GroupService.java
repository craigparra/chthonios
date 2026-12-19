package org.chthonios.iam.realm.user;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.access.RealmStore;

import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Works out every group a user is in: the groups their source holds plus those the realm's file and database
 * stores list them in. Answers are kept for a while, because a directory lookup is slow and every token asks.
 *
 * @since 1.0.0
 */
public class GroupService {

    /** The most group names the cache holds in all, so a few users with thousands of groups cannot fill memory. */
    public static final long DEFAULT_MAX_GROUP_NAMES = 500_000;

    /** The group every user is in as far as grants go. It is added for grants only and never listed. */
    public static final String AUTHENTICATED = "system:authenticated";

    private final Clock clock;
    private final MembershipEvidence.Resolver resolver;
    private final Cache<Key, Set<String>> cache;
    private final ConcurrentMap<Key, CompletableFuture<Set<String>>> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, AtomicLong> generations = new ConcurrentHashMap<>();

    /**
     * @param ttl           how long an answer is kept
     * @param maxGroupNames the most group names kept in all, counting a user with no groups as one
     */
    public GroupService(Duration ttl, long maxGroupNames) {
        this(ttl, maxGroupNames, Ticker.systemTicker());
    }

    /**
     * @param ttl           how long an answer is kept
     * @param maxGroupNames the most group names kept in all, counting a user with no groups as one
     * @param ticker        the clock the time to live is measured by
     */
    public GroupService(Duration ttl, long maxGroupNames, Ticker ticker) {
        this(ttl, maxGroupNames, ticker, Clock.systemUTC(), id -> null);
    }

    /**
     * @param ttl maximum cache duration
     * @param maxGroupNames maximum combined membership count
     * @param ticker elapsed time for local cache entries
     * @param clock wall clock for evidence deadlines
     * @param resolver trusted lookup by opaque evidence version
     */
    public GroupService(Duration ttl, long maxGroupNames, Ticker ticker, Clock clock, MembershipEvidence.Resolver resolver) {
        this.clock = clock;
        this.resolver = resolver;
        this.cache = Caffeine.newBuilder()
                .ticker(ticker)
                .expireAfterWrite(ttl)
                .maximumWeight(maxGroupNames)
                .weigher((Key key, Set<String> groups) -> Math.max(1, groups.size()))
                .executor(Runnable::run)
                .build();
    }

    /**
     * Source groups plus file and database groups, kept per realm and user for the cache time. It never holds
     * {@code system:authenticated}, which is a grant rule and not a group.
     *
     * @param realm    the realm
     * @param username the user, whatever the capitals
     * @return the group names, which cannot be changed
     * @throws SourceUnavailableException when a source or store had to be asked and could not answer; nothing is
     *                                    kept from a failed lookup
     */
    public Set<String> groups(Realm realm, String username) {
        return groups(realm, username, null);
    }

    /**
     * @param realm the realm
     * @param username the canonical subject
     * @param evidenceId trusted version, or null for local membership
     * @return only this sign-in's memberships
     */
    public Set<String> groups(Realm realm, String username, String evidenceId) {
        if (evidenceId == null) {
            if (ExternalIdentities.reserved(username)) {
                throw new SourceUnavailableException("External membership requires evidence");
            }
            return cached(realm, username, null);
        }
        var record = resolve(realm, username, evidenceId);
        return fromEvidence(realm, record);
    }

    /** Returns stored evidence. Fails when it belongs to another user or realm. */
    MembershipEvidence.Resolved resolve(Realm realm, String username, String evidenceId) {
        var record = resolver.resolve(evidenceId);
        if (record == null || !realm.name().equals(record.realm()) || !key(username).equals(key(record.subject()))
                || !evidenceId.equals(record.evidence().version())) {
            throw new SourceUnavailableException("Membership evidence unavailable");
        }
        return record;
    }

    /** Returns the groups that fresh evidence shows. */
    Set<String> fromEvidence(Realm realm, MembershipEvidence.Resolved record) {
        requireFresh(record.evidence());
        var groups = cached(realm, record.subject(), record);
        requireFresh(record.evidence());
        return groups;
    }

    private void requireFresh(MembershipEvidence evidence) {
        if (!clock.instant().isBefore(evidence.validUntil())) {
            throw new SourceUnavailableException("Membership evidence expired");
        }
    }

    private Set<String> cached(Realm realm, String username, MembershipEvidence.Resolved record) {
        long generation = generation(realm.name()).get();
        Key key = new Key(realm.name(), generation, key(username), record == null ? null : record.evidence());
        Set<String> known = cache.getIfPresent(key);
        if (known != null) {
            return known;
        }
        CompletableFuture<Set<String>> mine = new CompletableFuture<>();
        CompletableFuture<Set<String>> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return await(running, realm);
        }
        // The lookup runs here, outside any cache lock: a slow or failing source must not hold up other users,
        // and callers that arrived meanwhile share this one outcome instead of repeating the lookup in turn.
        try {
            known = cache.getIfPresent(key);
            if (known == null) {
                known = load(realm, username, record);
                cache.put(key, known);
            }
            mine.complete(known);
            return known;
        } catch (Throwable e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    // Each waiter gets an exception of its own, with the shared failure as the cause.
    private static Set<String> await(CompletableFuture<Set<String>> running, Realm realm) {
        try {
            return running.get();
        } catch (ExecutionException e) {
            throw new SourceUnavailableException("Groups of a user in realm " + realm.name() + " could not be read",
                    e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SourceUnavailableException("Interrupted while reading groups in realm " + realm.name(), e);
        }
    }

    /**
     * Drops everything known about a realm, including any lookup already under way, so a change to its groups
     * takes effect at once.
     *
     * @param realm the realm
     */
    public void forget(Realm realm) {
        long current = generation(realm.name()).incrementAndGet();
        cache.asMap().keySet().removeIf(k -> k.realm().equals(realm.name()) && k.generation() < current);
    }

    /**
     * Cuts groups to those a token's limit names. Capitals are ignored, because tokens that predate realms hold names
     * the way the older login changed them.
     *
     * @param groups the groups a user is in
     * @param names  the names to keep
     * @return the groups named, spelled as in {@code groups}
     */
    public static Set<String> named(Set<String> groups, Collection<String> names) {
        Set<String> keys = keys(names);
        return groups.stream().filter(group -> keys.contains(key(group))).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * @param names names of groups
     * @return what to compare them by when capitals are ignored
     */
    public static Set<String> keys(Collection<String> names) {
        return names.stream().map(GroupService::key).collect(Collectors.toUnmodifiableSet());
    }

    private static String key(String group) {
        return group.toLowerCase(Locale.ROOT);
    }

    private AtomicLong generation(String realm) {
        return generations.computeIfAbsent(realm, r -> new AtomicLong());
    }

    private Set<String> load(Realm realm, String username, MembershipEvidence.Resolved record) {
        try {
            Set<String> source = record == null ? realm.users().sourceGroups(username) : record.groups().get();
            Set<String> all = new HashSet<>(source);
            for (RealmStore store : realm.stores()) {
                all.addAll(store.groupsListing(username));
            }
            all.remove(AUTHENTICATED);
            return Set.copyOf(all);
        } catch (SourceUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SourceUnavailableException("Groups of a user in realm " + realm.name() + " could not be read", e);
        }
    }

    // The generation is part of the key so a lookup that began before forget() stores its answer where no later
    // call looks.
    private record Key(String realm, long generation, String username, MembershipEvidence evidence) {
    }
}
