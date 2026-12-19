package org.chthonios.iam.realm.user;

import org.chthonios.iam.realm.RealmProperties;
import org.chthonios.iam.realm.RealmProperties.DirectoryMapping;
import org.chthonios.iam.realm.RealmProperties.GroupsFrom;
import org.chthonios.iam.realm.RealmProperties.Provider;
import org.chthonios.iam.realm.Realms;
import org.chthonios.iam.realm.browser.BrowserSecrets;
import org.chthonios.iam.realm.browser.InteractiveAudit;
import org.chthonios.iam.realm.user.ProviderAdmission.Denied;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.iam.realm.browser.BrowserSecrets.digest;

/**
 * Persistent external links and encrypted membership snapshots shared by IAM replicas.
 *
 * @since 1.0.0
 */
@Component
public final class ExternalIdentities implements ExternalGroups {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PREFIX = "external-";
    private static final String GUID = "(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final Pattern ENTRA = Pattern.compile("https://login\\.microsoftonline\\.com/(" + GUID + ")/v2\\.0");
    private final Clock clock;
    private final JdbcTemplate jdbc;
    private final RealmProperties properties;
    private final Realms realms;
    private final BrowserSecrets secrets;
    private final Function<String, LdapSource> directory;
    @Autowired
    private InteractiveAudit audit;
    private final GraphGroups graph = new GraphGroups();

    /**
     * @param jdbc IAM database
     * @param properties provider registrations
     * @param realms local accounts
     * @param secrets shared protection of stored provider data
     * @param factories configured user sources
     * @param clock time of authentication
     */
    @Autowired
    public ExternalIdentities(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, RealmProperties properties,
                              Realms realms, BrowserSecrets secrets, List<UserSourceFactory> factories,
                              @Qualifier("iamBrowserClock") Clock clock) {
        this(jdbc, properties, realms, secrets, clock, realm -> factories.stream()
                .filter(factory -> factory.name().equals(LdapSource.NAME)).map(factory -> factory.create(realm))
                .filter(LdapSource.class::isInstance).map(LdapSource.class::cast).findFirst().orElse(null));
    }

    ExternalIdentities(JdbcTemplate jdbc, RealmProperties properties, Realms realms, BrowserSecrets secrets,
                       Clock clock, Function<String, LdapSource> directory) {
        this.clock = clock;
        this.jdbc = jdbc;
        this.properties = properties;
        this.realms = realms;
        this.secrets = secrets;
        this.directory = directory;
    }

    /** Returns whether a username has the form reserved for external identities. */
    static boolean reserved(String username) {
        return username != null && username.regionMatches(true, 0, PREFIX, 0, PREFIX.length())
                && username.substring(PREFIX.length()).matches(GUID);
    }

    /**
     * @param realm authenticating realm
     * @param issuer exact validated issuer
     * @param subject upstream subject
     * @param claims verified claims, never email or a username for linking
     * @return the same immutable link on every replica
     * @throws Denied when the mapping is missing, ambiguous or changed
     */
    public LinkedUser resolve(String realm, URI issuer, String subject, Map<String, Object> claims) {
        Instant authenticated = clock.instant();
        var registration = registrations(realm).entrySet().stream()
                .filter(e -> e.getValue().enabled() && e.getValue().issuerUri().toString().equals(issuer.toString()))
                .findFirst().orElseThrow(Denied::new);
        Provider provider = registration.getValue();
        if (subject == null || subject.isBlank() || subject.chars().anyMatch(Character::isISOControl)) {
            throw new Denied();
        }
        String tenant = tenant(provider);
        if (tenant != null && claims.containsKey("tid")
                && !(claims.get("tid") instanceof String tid && tid.equalsIgnoreCase(tenant))) {
            throw new Denied();
        }
        var snapshot = provider.groupsFrom() == GroupsFrom.CLAIM
                ? ExternalGroups.snapshot(claims, provider.groupsClaim()) : Set.<String>of();
        var mapping = provider.ldap();
        String stable = mapping == null ? null : claim(claims, mapping.claim());
        String account = mapping == null ? null : match(realm, mapping, stable).user().username();
        String oid;
        if (provider.groupsFrom() == GroupsFrom.GRAPH) {
            oid = claim(claims, "oid");
            if (!oid.matches(GUID)) {
                throw new Denied();
            }
        } else {
            // Recorded for every Entra provider so services can address the user. A missing or malformed one is
            // left out rather than refused, since nothing at sign-in depends on it.
            oid = tenant != null && claims.get("oid") instanceof String value && value.matches(GUID) ? value : null;
        }
        var binding = new Binding(mapping, stable, account, oid);
        String key = digest(subject);
        // The primary key enforces uniqueness of the reserved local namespace, including concurrent inserts.
        String id = UUID.randomUUID().toString();
        String local = mapping != null && mapping.link() ? account : PREFIX + id;
        try {
            var existing = find(realm, issuer.toString(), key);
            if (existing == null) {
                try {
                    jdbc.update("""
                            insert into external_identities(id, realm, provider, issuer, upstream_digest, subject, binding)
                            values (?, ?, ?, ?, ?, ?, ?)
                            """, id, realm, registration.getKey(), issuer.toString(), key, local,
                            secrets.encrypt("link/" + id + "/" + key, JSON.writeValueAsBytes(binding)));
                    if (audit != null) audit.record("link", realm, local, null, "success", null);
                } catch (DuplicateKeyException concurrent) {
                    // Another replica won the insert. Verify its link exactly like a subsequent login.
                }
                existing = find(realm, issuer.toString(), key);
            }
            if (existing != null && registration.getKey().equals(existing.provider())
                    && gainsOid(existing.binding(), binding) && validSubject(existing, binding)) {
                // A link made before object IDs were recorded gains its own once. The update only applies to the
                // binding it was read with, so of two sign-ins racing with different object IDs one is refused.
                // An update count of 0 means another sign-in changed the link first: the re-read and the equality
                // check below then decide, so the count itself is not needed.
                int updated = jdbc.update("update external_identities set binding = ? where id = ? and binding = ?",
                        secrets.encrypt("link/" + existing.id() + "/" + key, JSON.writeValueAsBytes(binding)),
                        existing.id(), existing.stored());
                if (updated == 1 && audit != null) audit.record("link.oid", realm, existing.subject(), null, "success", null);
                existing = find(realm, issuer.toString(), key);
            }
            if (existing != null && tenant != null && provider.groupsFrom() != GroupsFrom.GRAPH
                    && binding.oid() == null && existing.binding().oid() != null
                    && existing.binding().withoutOid().equals(binding)) {
                // The upstream subject already identifies the link, so a sign-in without the optional object ID
                // keeps the recorded one. A different object ID still fails the comparison below.
                binding = existing.binding();
            }
            if (existing == null || !registration.getKey().equals(existing.provider())
                    || !existing.binding().equals(binding) || !validSubject(existing, binding)) {
                throw new Denied();
            }
            return new LinkedUser(existing.id(), realm, existing.provider(), existing.subject(), provider, binding, snapshot, authenticated);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    private Link find(String realm, String issuer, String key) {
        return jdbc.query("""
                select id, provider, subject, binding from external_identities
                where realm = ? and issuer = ? and upstream_digest = ?
                """, (rs, n) -> new Link(rs.getString("id"), rs.getString("provider"), rs.getString("subject"),
                read("link/" + rs.getString("id") + "/" + key, rs.getString("binding"), Binding.class),
                rs.getString("binding")), realm, issuer, key).stream().findFirst().orElse(null);
    }

    private static boolean gainsOid(Binding stored, Binding fresh) {
        return stored.oid() == null && fresh.oid() != null && stored.equals(fresh.withoutOid());
    }

    /**
     * A provider is Microsoft Entra exactly when its issuer is {@code https://login.microsoftonline.com/<tenant>/v2.0}.
     *
     * @param provider a registration
     * @return the Entra tenant its issuer names, in lower case, or null when it is not an Entra issuer
     */
    public static String tenant(Provider provider) {
        var matcher = provider.issuerUri() == null ? null : ENTRA.matcher(provider.issuerUri().toString());
        return matcher != null && matcher.matches() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * The Entra object IDs a subject signed in with, for services that address people in Microsoft 365. A link
     * gains its object ID at its first sign-in after it is recorded, so an older link has none until then.
     * A link made through a directory mapping is listed only while that mapping is configured and still leads to
     * the same account, because a username can pass to another person. Admission is deliberately not checked again:
     * a link whose sign-ins the provider's admission rule now refuses is still listed, because it still names the
     * subject's own Entra account.
     *
     * @param realm the realm
     * @param subject the realm subject exactly as tokens name it
     * @return one entry per link through an enabled Entra provider that has an object ID, in provider order
     * @throws SourceUnavailableException when the database, the directory of a mapped link or the protection of
     *         stored links fails
     */
    public List<EntraIdentity> entra(String realm, String subject) {
        var settings = properties.realms().get(realm);
        if (settings == null || subject == null) {
            return List.of();
        }
        return listed(realm, settings.providers(), "subject", subject).map(Listed::identity)
                .sorted(Comparator.comparing(EntraIdentity::provider).thenComparing(EntraIdentity::oid)).toList();
    }

    /**
     * Everyone who signed in through one Entra provider, for services that read a whole Entra tenant. A link is
     * listed by the same rules as {@link #entra}, so a realm with directory mappings costs one directory lookup for
     * each mapped link.
     *
     * @param realm    the realm
     * @param provider the registration's name in the realm
     * @return one entry per link that has an object ID, in subject order, or empty when the realm offers no such
     *         enabled Entra provider, which is not the same as a provider nobody has used
     * @throws SourceUnavailableException as {@link #entra} does, so a partial list is never returned
     */
    public Optional<List<EntraSubject>> entraSubjects(String realm, String provider) {
        var settings = properties.realms().get(realm);
        var registration = settings == null || provider == null ? null : settings.providers().get(provider);
        if (registration == null || !registration.enabled() || tenant(registration) == null) {
            return Optional.empty();
        }
        return Optional.of(listed(realm, settings.providers(), "provider", provider)
                .map(link -> new EntraSubject(link.subject(), link.identity().tenant(), link.identity().oid()))
                .sorted(Comparator.comparing(EntraSubject::subject).thenComparing(EntraSubject::oid)).toList());
    }

    /**
     * The links that may be listed, by the rules of {@link #entra}.
     *
     * @param column the fixed name of the column to match
     */
    private Stream<Listed> listed(String realm, Map<String, Provider> providers, String column, String value) {
        List<Listed> links;
        try {
            links = jdbc.query("""
                    select id, provider, issuer, upstream_digest, subject, binding from external_identities
                    where realm = ? and %s = ?
                    """.formatted(column), (rs, n) -> {
                var provider = providers.get(rs.getString("provider"));
                String tenant = provider == null || !provider.enabled() ? null : tenant(provider);
                if (tenant == null || !provider.issuerUri().toString().equals(rs.getString("issuer"))) {
                    return null;
                }
                var binding = read("link/" + rs.getString("id") + "/" + rs.getString("upstream_digest"),
                        rs.getString("binding"), Binding.class);
                return binding.oid() == null || !Objects.equals(binding.mapping(), provider.ldap()) ? null
                        : new Listed(rs.getString("subject"), new EntraIdentity(rs.getString("provider"),
                        rs.getString("issuer"), tenant, binding.oid()), binding);
            }, realm, value);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
        // The directory is asked only now, when no database connection is held.
        return links.stream().filter(Objects::nonNull).filter(link -> current(realm, link.binding()));
    }

    private boolean current(String realm, Binding binding) {
        try {
            verify(realm, binding);
            return true;
        } catch (Denied stale) {
            return false;
        }
    }

    /**
     * @return the directory's entry for a mapped link, or null when the link has no mapping
     * @throws Denied when the stable identifier no longer leads to the account the link was made with
     * @throws SourceUnavailableException when the directory cannot answer
     */
    private LdapLink.Match verify(String realm, Binding binding) {
        if (binding.mapping() == null) {
            return null;
        }
        var match = match(realm, binding.mapping(), binding.stable());
        if (!binding.account().equals(match.user().username())) {
            throw new Denied();
        }
        return match;
    }

    private static boolean validSubject(Link link, Binding binding) {
        return binding.mapping() != null && binding.mapping().link()
                ? link.subject().equals(binding.account()) : link.subject().equals(PREFIX + link.id());
    }

    private Map<String, Provider> registrations(String realm) {
        var settings = properties.realms().get(realm);
        if (settings == null) {
            throw new Denied();
        }
        return settings.providers();
    }

    private static String claim(Map<String, Object> claims, String name) {
        if (!(claims.get(name) instanceof String value) || value.isBlank() || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new Denied();
        }
        return value;
    }

    private LdapLink.Match match(String realm, DirectoryMapping mapping, String stable) {
        if (!LdapLink.valid(mapping)) {
            throw new Denied();
        }
        var ldap = directory.apply(realm);
        if (ldap == null) {
            throw unavailable();
        }
        try {
            var result = ldap.match(mapping.attribute(), stable);
            if (mapping.link()) {
                var local = realms.find(realm).orElseThrow(Denied::new).users()
                        .find(result.user().username()).orElseThrow(Denied::new);
                if (!local.equals(result.user())) {
                    throw new Denied();
                }
            }
            return result;
        } catch (SourceUnavailableException failure) {
            throw unavailable();
        }
    }

    @Override
    public Set<String> load(LinkedUser user) {
        var match = verify(user.realm(), user.binding);
        return switch (user.settings.groupsFrom()) {
            case CLAIM -> user.snapshot;
            case LDAP -> match.groups().get();
            case GRAPH -> graph.load(user);
        };
    }

    /** Returns how long a user's group evidence is trusted. */
    Duration ttl(Provider provider) {
        // Live sources are checked again on use. Their reference spans the maximum one-year PAT plus sign-in.
        if (provider.groupsFrom() != GroupsFrom.CLAIM) {
            return Duration.ofDays(374);
        }
        return provider.claimTtl() == null ? properties.groupsCacheTtl() : provider.claimTtl();
    }

    /**
     * Stores evidence of a user's groups when they signed in. Requires a new sign-in if that evidence would already
     * have expired.
     */
    MembershipEvidence save(LinkedUser user, Instant now) {
        var evidence = new MembershipEvidence(user.provider(), BrowserSecrets.random(),
                Instant.ofEpochSecond(user.authenticated.plus(ttl(user.settings)).getEpochSecond()));
        if (!now.isBefore(evidence.validUntil())) {
            throw new ProviderAdmission.ReauthenticationRequired();
        }
        var snapshot = new Snapshot(fingerprint(user), user.snapshot);
        try {
            jdbc.update("delete from external_evidence where expires_at <= ?", now.getEpochSecond());
            jdbc.update("""
                    insert into external_evidence(version, identity_id, expires_at, snapshot) values (?, ?, ?, ?)
                    """, evidence.version(), user.id(), evidence.validUntil().getEpochSecond(),
                    secrets.encrypt("groups/" + evidence.version() + "/" + evidence.validUntil().getEpochSecond(),
                            JSON.writeValueAsBytes(snapshot)));
            return evidence;
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    /** Restores a user and their evidence. Fails when the provider's settings have changed since. */
    Stored restore(String version) {
        try {
            return jdbc.query("""
                    select i.*, e.expires_at, e.snapshot from external_evidence e
                    join external_identities i on i.id = e.identity_id where e.version = ?
                    """, (rs, n) -> {
                String realm = rs.getString("realm");
                String key = rs.getString("provider");
                var settings = registrations(realm).get(key);
                if (settings == null || !settings.enabled() || !settings.issuerUri().toString().equals(rs.getString("issuer"))) {
                    throw new Denied();
                }
                String id = rs.getString("id");
                var binding = read("link/" + id + "/" + rs.getString("upstream_digest"), rs.getString("binding"), Binding.class);
                var data = read("groups/" + version + "/" + rs.getLong("expires_at"),
                        rs.getString("snapshot"), Snapshot.class);
                var user = new LinkedUser(id, realm, key, rs.getString("subject"), settings, binding, data.groups(), null);
                if (!matches(data, user) || !Objects.equals(binding.mapping(), settings.ldap())) {
                    throw new Denied();
                }
                return new Stored(user, new MembershipEvidence(key, version, Instant.ofEpochSecond(rs.getLong("expires_at"))));
            }, version).stream().findFirst().orElseThrow(ProviderAdmission.ReauthenticationRequired::new);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
    }

    /**
     * Whether a snapshot was taken of this link. Evidence issued before a non-Graph Entra link gained its object ID
     * was fingerprinted without one, so it also matches that link without its object ID. This only matters for such
     * evidence, and only until it expires; a fingerprint without the object ID cannot be issued after the upgrade.
     */
    private boolean matches(Snapshot data, LinkedUser user) {
        if (data.fingerprint().equals(fingerprint(user))) {
            return true;
        }
        var settings = user.settings;
        var binding = user.binding;
        return binding.oid() != null && tenant(settings) != null && settings.groupsFrom() != GroupsFrom.GRAPH
                && data.fingerprint().equals(fingerprint(new LinkedUser(user.id(), user.realm(), user.provider(),
                user.subject(), settings, binding.withoutOid(), null, null)));
    }

    private String fingerprint(LinkedUser user) {
        var settings = user.settings;
        return digest(JSON.writeValueAsString(List.of(user.id(), user.realm(), user.provider(), user.subject(),
                user.binding, settings.issuerUri(), settings.clientId(), settings.groupsFrom(), settings.groupsClaim(),
                ttl(settings).toString(), settings.graph() == null ? "" : List.of(settings.graph().baseUri(),
                        settings.graph().tokenUri(), settings.graph().clientId()))));
    }

    private <T> T read(String context, String payload, Class<T> type) {
        try {
            return JSON.readValue(secrets.decrypt(context, payload).orElseThrow(), type);
        } catch (RuntimeException failure) {
            throw unavailable();
        }
    }

    private static SourceUnavailableException unavailable() {
        return new SourceUnavailableException("External identity unavailable");
    }

    private record Link(String id, String provider, String subject, Binding binding, String stored) {}

    private record Listed(String subject, EntraIdentity identity, Binding binding) {}

    /** The directory account that an external identity maps to. */
    record Binding(DirectoryMapping mapping, String stable, String account, String oid) {
        /** Returns the binding without the Entra object ID. */
        Binding withoutOid() {
            return new Binding(mapping, stable, account, null);
        }
    }

    /**
     * A link through an Entra provider.
     *
     * @param provider the registration's name in the realm
     * @param issuer   its exact issuer
     * @param tenant   the Entra tenant ID its issuer names
     * @param oid      the user's object ID in that tenant
     */
    public record EntraIdentity(String provider, String issuer, String tenant, String oid) {}

    /**
     * A realm subject and the Entra account they signed in with.
     *
     * @param subject the realm subject exactly as tokens name it
     * @param tenant  the Entra tenant ID the provider's issuer names
     * @param oid     the user's object ID in that tenant
     */
    public record EntraSubject(String subject, String tenant, String oid) {}
    private record Snapshot(String fingerprint, Set<String> groups) {}
    /** A linked user and the evidence of their groups. */
    record Stored(LinkedUser user, MembershipEvidence evidence) {}
}
