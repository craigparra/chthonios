package org.chthonios.core.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Iam;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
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
 * Reads group membership as the service. Callers for the same user and evidence version share memberships for
 * up to a minute, even when their tokens have different group limits. In the default realm, names containing a colon are excluded
 * because they could match a RoleBinding for another realm.
 *
 * @since 1.0.0
 */
public class GroupLookup {

    private final Clock clock;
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
        this(iam, tokens, ticker, Clock.systemUTC());
    }

    GroupLookup(Iam iam, ServiceToken tokens, Ticker ticker, Clock clock) {
        this.clock = clock;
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
        return groups(caller, false);
    }

    /** Resolve membership at a protected operation boundary without reusing an older answer. */
    public Set<String> freshGroups(AuthenticationDetails caller) throws ServiceUnavailableException {
        return groups(caller, true);
    }

    private Set<String> groups(AuthenticationDetails caller, boolean fresh) throws ServiceUnavailableException {
        if (caller.subject().startsWith("client:")) {
            return Set.of();
        }
        String realm = caller.realm();
        requireFresh(caller);
        Set<String> groups = fresh ? load(realm, caller.subject(), caller.evidenceId())
                : all(new Key(realm, lower(caller.subject()), caller.evidenceId()), caller.subject());
        requireFresh(caller);
        if (caller.groupLimit() != null) {
            Set<String> limit = caller.groupLimit().stream().map(GroupLookup::lower).collect(Collectors.toSet());
            groups = groups.stream().filter(g -> limit.contains(lower(g))).collect(Collectors.toUnmodifiableSet());
        }
        if ("default".equals(realm)) {
            return groups;
        }
        return groups.stream().map(g -> realm + ":" + g).collect(Collectors.toUnmodifiableSet());
    }

    private void requireFresh(AuthenticationDetails caller) throws ServiceUnavailableException {
        if (caller.evidenceExp() != null && clock.instant().getEpochSecond() >= caller.evidenceExp()) {
            throw new ServiceUnavailableException();
        }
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
                known = load(key.realm(), subject, key.evidenceId());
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

    private Set<String> load(String realm, String subject, String evidenceId) throws ServiceUnavailableException {
        Iam.Reply reply = request(realm, subject, evidenceId);
        if (reply.status() == 401) {
            reply = request(realm, subject, evidenceId);
        }
        JsonNode body = reply.body();
        // A cached service token can outlive its realm, which also gives a 404.
        if (evidenceId == null && reply.status() == 404 && body != null && body.path("error").isString()
                && "user_not_found".equals(body.get("error").stringValue())) {
            return Set.of();
        }
        if (reply.status() != 200 || body == null || !body.path("subject").isString()
                || !matchesEvidence(body, evidenceId)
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

    private static boolean matchesEvidence(JsonNode body, String evidenceId) {
        if (evidenceId == null) {
            return !body.has("evidence_id");
        }
        return body.path("evidence_id").isString() && evidenceId.equals(body.get("evidence_id").stringValue());
    }

    private Iam.Reply request(String realm, String subject, String evidenceId) throws ServiceUnavailableException {
        String token = tokens.get(realm);
        Iam.Reply reply;
        try {
            reply = iam.call(realm, "groups", Iam.bearer(token), evidenceId == null
                    ? Map.of("subject", subject) : Map.of("subject", subject, "evidence_id", evidenceId));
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

    private record Key(String realm, String user, String evidenceId) {
    }
}
