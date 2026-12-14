package org.chthonios.core.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.stream.Collectors;

/**
 * Reads group membership as the service. Callers for one user share the same memberships for a minute, even when
 * their tokens have different group limits. In the default realm, names containing a colon are excluded
 * because they could match a RoleBinding for another realm.
 *
 * @since 1.0.0
 */
public class GroupLookup {

    private final Iam iam;
    private final ServiceToken tokens;
    private final Cache<Key, Set<String>> cache;
    private final ConcurrentMap<Key, CompletableFuture<Set<String>>> inFlight = new ConcurrentHashMap<>();

    /**
     * @param iam    the bus client
     * @param tokens the service's own tokens for IAM
     */
    public GroupLookup(Iam iam, ServiceToken tokens) {
        this(iam, tokens, Ticker.systemTicker());
    }

    GroupLookup(Iam iam, ServiceToken tokens, Ticker ticker) {
        this.iam = iam;
        this.tokens = tokens;
        cache = Caffeine.newBuilder().ticker(ticker).maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1)).build();
    }

    /**
     * @param caller the checked identity
     * @return the caller's groups within the token's limit, qualified for RoleBindings outside the default realm
     * @throws ServiceUnavailableException when IAM cannot answer
     */
    public Set<String> groups(AuthenticationDetails caller) throws ServiceUnavailableException {
        if (caller.subject().startsWith("client:")) {
            return Set.of();
        }
        String realm = caller.realm();
        Set<String> groups = all(new Key(realm, lower(caller.subject())), caller.subject());
        if (caller.groupLimit() != null) {
            Set<String> limit = caller.groupLimit().stream().map(GroupLookup::lower).collect(Collectors.toSet());
            groups = groups.stream().filter(g -> limit.contains(lower(g))).collect(Collectors.toUnmodifiableSet());
        }
        if ("default".equals(realm)) {
            return groups;
        }
        return groups.stream().map(g -> realm + ":" + g).collect(Collectors.toUnmodifiableSet());
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    // Share failures too, without caching them or holding a cache lock across a bus call.
    private Set<String> all(Key key, String subject) throws ServiceUnavailableException {
        Set<String> known = cache.getIfPresent(key);
        if (known != null) {
            return known;
        }
        var mine = new CompletableFuture<Set<String>>();
        var running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            try {
                return running.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ServiceUnavailableException();
            } catch (ExecutionException e) {
                throw new ServiceUnavailableException();
            }
        }
        try {
            known = cache.getIfPresent(key);
            if (known == null) {
                known = load(key.realm(), subject);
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

    private Set<String> load(String realm, String subject) throws ServiceUnavailableException {
        Iam.Reply reply = request(realm, subject);
        if (reply.status() == 401) {
            reply = request(realm, subject);
        }
        JsonNode body = reply.body();
        // A cached service token can outlive its realm, which also gives a 404.
        if (reply.status() == 404 && body != null && body.path("error").isString()
                && "user_not_found".equals(body.get("error").stringValue())) {
            return Set.of();
        }
        if (reply.status() != 200 || body == null || !body.path("subject").isString()
                || !lower(subject).equals(lower(body.get("subject").stringValue())) || !body.path("groups").isArray()) {
            throw tokens.unavailable(realm, "groups", reply.status());
        }
        Set<String> groups = new HashSet<>();
        for (JsonNode group : body.get("groups")) {
            if (!group.isString() || group.stringValue().isBlank()) {
                throw tokens.unavailable(realm, "groups", reply.status());
            }
            String name = group.stringValue();
            if (!"default".equals(realm) || !name.contains(":")) {
                groups.add(name);
            }
        }
        return Set.copyOf(groups);
    }

    private Iam.Reply request(String realm, String subject) throws ServiceUnavailableException {
        String token = tokens.get(realm);
        Iam.Reply reply;
        try {
            reply = iam.call(realm, "groups", Iam.bearer(token), Map.of("subject", subject));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw tokens.unavailable(realm, "groups", null);
        } catch (Exception e) {
            throw tokens.unavailable(realm, "groups", null);
        }
        if (reply.status() == 401) {
            tokens.rejected(realm, token);
        }
        return reply;
    }

    private record Key(String realm, String user) {
    }
}
