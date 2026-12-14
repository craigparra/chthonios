package org.chthonios.iam.realm.pat;

import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.ShippedGrants;
import org.chthonios.iam.realm.access.Access;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.pat.PatStore.Digests;
import org.chthonios.iam.realm.pat.PatStore.StoredPat;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.RealmUser;
import org.chthonios.iam.realm.web.Caller;
import org.chthonios.iam.realm.web.OAuthErrors;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_ITERATIONS;
import static org.chthonios.core.conf.Properties.IAM_DIGEST_SALT;

/**
 * Issues, lists, revokes and checks personal access tokens (PATs). A PAT never does more than the token that made it
 * could, nor more than its owner is granted at the moment it is used.
 *
 * @since 1.0.0
 */
@Service
public class PatService {

    private static final String PREFIX = "pat-";
    // The release before realms knows nothing of scopes or realms, and may still run on the same database. It digests
    // the token alone, so it can never find a token that is stored under the digest of something else.
    private static final String DIGEST_DOMAIN = "realm-pat:";
    private static final int MAX_VALUE = 256;
    private static final int MAX_ID = 512;

    private final PatStore store;
    private final EncryptionService encryption;
    private final AccessService access;
    private final TargetPolicy targets;
    private final GroupService groups;
    private final ShippedGrants shipped;
    private final Duration defaultTtl;
    private final String salt;
    private final int iterations;

    /**
     * @param jdbc       the IAM database
     * @param encryption what digests tokens
     * @param access     the decider of what an owner is granted
     * @param targets    the audience policy
     * @param groups     the finder of an owner's groups
     * @param shipped    the scopes of PATs that predate scopes
     * @param properties the realm settings, for how long a PAT lasts when its owner does not say
     * @param salt       the salt of the digests
     * @param iterations the rounds of the digests
     */
    public PatService(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, EncryptionService encryption,
                      AccessService access, TargetPolicy targets, GroupService groups, ShippedGrants shipped,
                      RealmProperties properties,
                      @Value(IAM_DIGEST_SALT) String salt, @Value(IAM_DIGEST_ITERATIONS) int iterations) {
        this.store = new PatStore(jdbc);
        this.encryption = encryption;
        this.access = access;
        this.targets = targets;
        this.groups = groups;
        this.shipped = shipped;
        this.defaultTtl = properties.accessTokenTtl();
        this.salt = salt;
        this.iterations = iterations;
    }

    /**
     * @param token a bearer token
     * @return whether it has the form of a PAT, whether or not it is one
     */
    public static boolean isPat(String token) {
        return token.startsWith(PREFIX);
    }

    /**
     * Makes a PAT for the caller. What the request leaves out comes from the calling token, never from its owner, so a
     * limited token cannot make an unlimited one. A PAT made with a PAT never outlives it.
     *
     * @param caller  a user who may manage their PATs
     * @param request what is asked for
     * @return the PAT, with its token
     * @throws OAuth2AuthenticationException {@code invalid_request} when the request makes no sense,
     *                                       {@code access_denied} when it asks for more than the calling token allows,
     *                                       {@code invalid_target} for conflicting application audiences,
     *                                       {@code invalid_token} for a missing or ambiguous caller
     */
    public Pat issue(Caller caller, PatRequest request) {
        Instant now = Instant.now();
        requireText(request.name());
        requireValues(request.audience());
        if (request.audience().isEmpty()) {
            throw invalid();
        }
        if (request.scope() != null) {
            requireValues(request.scope());
        }
        if (request.groups() != null) {
            requireValues(request.groups());
        }
        long expires = request.expires() != null ? request.expires() : earlier(now.plus(defaultTtl),
                caller.patExpires()).toEpochMilli();
        if (expires <= now.toEpochMilli() || expires > now.atZone(ZoneOffset.UTC).plusYears(1).toInstant()
                .toEpochMilli()) {
            throw invalid();
        }
        if (caller.patExpires() != null && expires > caller.patExpires().toEpochMilli()) {
            throw denied();
        }
        if (targets.ambiguous(caller.audiences())) {
            throw OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN);
        }
        if (targets.ambiguous(Set.copyOf(request.audience()))) {
            throw OAuthErrors.refused(OAuthErrors.INVALID_TARGET);
        }
        requireWithin(request.audience(), caller.audiences());

        Realm realm = caller.realm();
        RealmUser owner = realm.users().find(caller.subject())
                .orElseThrow(() -> OAuthErrors.refused(OAuth2ErrorCodes.INVALID_TOKEN));
        List<String> groupLimit = groupLimit(caller, owner, request.groups());
        Access allowed = access.stillGranted(realm, owner.username(), request.audience().stream()
                        .collect(Collectors.toMap(Function.identity(), audience -> caller.scopes())),
                        groupLimit == null ? null : Set.copyOf(groupLimit))
                .orElseThrow(PatService::denied);
        requireWithin(request.audience(), allowed.audiences());
        if (request.scope() != null) {
            requireWithin(request.scope(), allowed.scopes());
        }
        List<String> scope = sorted(request.scope() != null ? request.scope() : allowed.scopes());
        // Granted scopes may be longer than a PAT can store.
        requireValues(scope);

        String token = PREFIX + Base64.getEncoder()
                .encodeToString(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        StoredPat pat = new StoredPat(UUID.randomUUID().toString(), owner.username(), request.name(), expires, false,
                sorted(request.audience()), scope, groupLimit);
        store.insert(realm.name(), pat, digest(DIGEST_DOMAIN + token));
        return shown(pat, token);
    }

    private static Instant earlier(Instant one, Instant other) {
        return other == null || one.isBefore(other) ? one : other;
    }

    private List<String> groupLimit(Caller caller, RealmUser owner, List<String> asked) {
        Set<String> limit = caller.groupLimit();
        Collection<String> wanted = asked != null ? asked : limit;
        if (wanted == null || wanted.isEmpty()) {
            return wanted == null ? null : List.of();
        }
        Set<String> held = groups.groups(caller.realm(), owner.username());
        if (limit == null) {
            requireWithin(wanted, held);
            return sorted(wanted);
        }
        Set<String> named = new HashSet<>(GroupService.named(held, wanted));
        Set<String> found = GroupService.keys(named);
        if (asked != null) {
            requireWithin(GroupService.keys(asked), found);
            requireWithin(GroupService.keys(asked), GroupService.keys(limit));
        } else {
            // The owner may be in these again one day, so they stay part of the limit.
            limit.stream().filter(group -> !found.containsAll(GroupService.keys(Set.of(group)))).forEach(named::add);
        }
        return sorted(named);
    }

    /**
     * @param caller a user who may manage their PATs
     * @return the caller's PATs of this realm that are not revoked, without their tokens
     */
    public List<Pat> list(Caller caller) {
        return list(caller.realm(), caller.subject());
    }

    /**
     * @param realm    the realm being administered
     * @param username the owner, whatever the capitals
     * @return the owner's unrevoked PATs, including those that predate realms, without the tokens themselves
     */
    public List<Pat> list(Realm realm, String username) {
        return store.ownedBy(realm.name(), username, owner(username)).stream().map(pat -> shown(pat, null)).toList();
    }

    /**
     * @param caller a user who may manage their PATs
     * @param id     the PAT's ID
     * @return false when the caller has no such PAT in this realm, or it is already revoked
     */
    public boolean revoke(Caller caller, String id) {
        return revoke(caller.realm(), id, caller::is);
    }

    /**
     * Revokes a PAT of any owner in this realm as part of the administrator's transaction.
     *
     * @param realm the realm being administered
     * @param id    the PAT's ID
     * @return false if the realm has no such PAT or it was already revoked
     */
    public boolean revoke(Realm realm, String id) {
        return revoke(realm, id, owner -> true);
    }

    private boolean revoke(Realm realm, String id, Predicate<String> owner) {
        return id.length() <= MAX_ID && isClean(id) && store.revoke(realm.name(), id, owner);
    }

    /**
     * Revokes every PAT of a user, those that predate realms included. Within a transaction on IAM's database it is
     * part of that transaction.
     *
     * @param realm    the realm
     * @param username the user, whatever the capitals
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the database could not be changed
     */
    public void revokeAll(Realm realm, String username) {
        store.revokeAll(realm.name(), owner(username));
    }

    private static Predicate<String> owner(String username) {
        String key = username.toLowerCase(Locale.ROOT);
        return subject -> subject.toLowerCase(Locale.ROOT).equals(key);
    }

    /**
     * @param realm the realm
     * @param token the token
     * @return whether it is a PAT of the realm that is neither revoked nor expired, even if its owner can no longer
     *         use it
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the database could not answer
     */
    public boolean isRevocable(Realm realm, String token) {
        return stored(realm, token).isPresent();
    }

    /**
     * Says whose a PAT is and what it can do now.
     *
     * @param realm the realm
     * @param token the token
     * @return the owner, or empty if the PAT is unknown, revoked, expired, ambiguous or from another realm,
     *         or the owner no longer exists or is granted none of its audiences
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException when the database or the owner's source could
     *                                                                 not answer
     */
    public Optional<Caller> check(Realm realm, String token) {
        return find(realm, token).map(ActivePat::caller);
    }

    /**
     * Does the same as {@link #check} and also says when the PAT stops working.
     *
     * @param realm the realm
     * @param token the token
     * @return the owner and the expiry, or empty as for {@link #check}
     * @throws org.chthonios.iam.realm.user.SourceUnavailableException as for {@link #check}
     */
    public Optional<ActivePat> find(Realm realm, String token) {
        return stored(realm, token)
                .filter(pat -> !targets.ambiguous(Set.copyOf(pat.audience())))
                .flatMap(pat -> realm.users().find(pat.subject()).flatMap(owner -> active(realm, owner, pat)));
    }

    private Optional<StoredPat> stored(Realm realm, String token) {
        return isPat(token) ? store.findActive(realm.name(), new Digests(digest(DIGEST_DOMAIN + token), digest(token)),
                System.currentTimeMillis()) : Optional.empty();
    }

    private Optional<ActivePat> active(Realm realm, RealmUser owner, StoredPat pat) {
        Set<String> stored = Set.copyOf(pat.scope());
        Set<String> limit = pat.groups() == null ? null : Set.copyOf(pat.groups());
        Instant expires = Instant.ofEpochMilli(pat.expires());
        return access.stillGranted(realm, owner.username(), pat.audience().stream().collect(Collectors.toMap(
                        Function.identity(),
                        audience -> pat.scopesFromAudience() ? shipped.scopes(audience) : stored)),
                        // The limit of a PAT that predates scopes has only ever cut the groups it shows.
                        pat.scopesFromAudience() ? null : limit)
                .map(now -> new ActivePat(new Caller(realm, owner.username(), false, now.audiences(), now.scopes(),
                        limit, expires, null), expires));
    }

    private Pat shown(StoredPat pat, String token) {
        List<String> scope = pat.scopesFromAudience() ? sorted(pat.audience().stream()
                .flatMap(audience -> shipped.scopes(audience).stream()).collect(Collectors.toSet())) : pat.scope();
        return new Pat(pat.id(), pat.name(), token, pat.audience(), scope, pat.groups(), pat.expires());
    }

    private String digest(String token) {
        try {
            return encryption.digest(salt, iterations, null, token);
        } catch (Exception e) {
            throw new IllegalStateException("A personal access token could not be digested", e);
        }
    }

    private static List<String> sorted(Collection<String> values) {
        return values.stream().sorted().toList();
    }

    private static void requireWithin(Collection<String> asked, Set<String> allowed) {
        if (!allowed.containsAll(asked)) {
            throw denied();
        }
    }

    // What passes here fits its column, so the database can refuse it only by failing.
    private static void requireValues(List<String> values) {
        if (values == null) {
            throw invalid();
        }
        values.forEach(PatService::requireText);
        if (new HashSet<>(values).size() < values.size()) {
            throw invalid();
        }
    }

    private static void requireText(String value) {
        if (value == null || value.isBlank() || value.length() > MAX_VALUE || !isClean(value)) {
            throw invalid();
        }
    }

    // PostgreSQL cannot store a NUL, and half of a surrogate pair cannot be written as JSON.
    private static boolean isClean(String value) {
        return value.codePoints().noneMatch(c -> Character.isISOControl(c)
                || Character.getType(c) == Character.SURROGATE);
    }

    private static OAuth2AuthenticationException invalid() {
        return OAuthErrors.refused(OAuth2ErrorCodes.INVALID_REQUEST);
    }

    private static OAuth2AuthenticationException denied() {
        return OAuthErrors.refused(OAuth2ErrorCodes.ACCESS_DENIED);
    }

    /**
     * A PAT that works now.
     *
     * @param caller  its owner, with what it allows
     * @param expires when it stops working
     */
    public record ActivePat(Caller caller, Instant expires) {
    }
}
