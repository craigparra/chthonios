package org.chthonios.iam.realm.user;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.access.RealmStore;

import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Works out every group a user is in: the groups their source holds plus those the realm's file and database
 * stores list them in. Answers are kept for a while, because a directory lookup is slow and every token asks.
 *
 * @since 1.0.0
 */
public class GroupService {

    /** The most group names the cache holds in all, so a few users with thousands of groups cannot fill memory. */
    public static final long DEFAULT_MAX_GROUP_NAMES = 500_000;

    private final Cache<Key, Set<String>> cache;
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
        long generation = generation(realm.name()).get();
        Key key = new Key(realm.name(), generation, username.toLowerCase(Locale.ROOT));
        return cache.get(key, k -> load(realm, username));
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

    private AtomicLong generation(String realm) {
        return generations.computeIfAbsent(realm, r -> new AtomicLong());
    }

    private Set<String> load(Realm realm, String username) {
        try {
            Set<String> all = new HashSet<>(realm.users().sourceGroups(username));
            for (RealmStore store : realm.stores()) {
                all.addAll(store.groupsListing(username));
            }
            return Set.copyOf(all);
        } catch (SourceUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SourceUnavailableException("Groups of a user in realm " + realm.name() + " could not be read", e);
        }
    }

    // The generation is part of the key so a lookup that began before forget() stores its answer where no later
    // call looks.
    private record Key(String realm, long generation, String username) {
    }
}
