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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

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

    static boolean reserved(String username) {
        return username != null && username.regionMatches(true, 0, PREFIX, 0, PREFIX.length())
                && username.substring(PREFIX.length()).matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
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
        var snapshot = provider.groupsFrom() == GroupsFrom.CLAIM
                ? ExternalGroups.snapshot(claims, provider.groupsClaim()) : Set.<String>of();
        var mapping = provider.ldap();
        String stable = mapping == null ? null : claim(claims, mapping.claim());
        String account = mapping == null ? null : match(realm, mapping, stable).user().username();
        String oid = provider.groupsFrom() == GroupsFrom.GRAPH ? claim(claims, "oid") : null;
        if (oid != null && !oid.matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new Denied();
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
                read("link/" + rs.getString("id") + "/" + key, rs.getString("binding"), Binding.class)),
                realm, issuer, key).stream().findFirst().orElse(null);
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
        var binding = user.binding;
        LdapLink.Match match = null;
        if (binding.mapping() != null) {
            match = match(user.realm(), binding.mapping(), binding.stable());
            if (!binding.account().equals(match.user().username())) {
                throw new Denied();
            }
        }
        return switch (user.settings.groupsFrom()) {
            case CLAIM -> user.snapshot;
            case LDAP -> match.groups().get();
            case GRAPH -> graph.load(user);
        };
    }

    Duration ttl(Provider provider) {
        // Live sources are checked again on use. Their reference spans the maximum one-year PAT plus sign-in.
        if (provider.groupsFrom() != GroupsFrom.CLAIM) {
            return Duration.ofDays(374);
        }
        return provider.claimTtl() == null ? properties.groupsCacheTtl() : provider.claimTtl();
    }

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
                if (!data.fingerprint().equals(fingerprint(user)) || !Objects.equals(binding.mapping(), settings.ldap())) {
                    throw new Denied();
                }
                return new Stored(user, new MembershipEvidence(key, version, Instant.ofEpochSecond(rs.getLong("expires_at"))));
            }, version).stream().findFirst().orElseThrow(ProviderAdmission.ReauthenticationRequired::new);
        } catch (DataAccessException failure) {
            throw unavailable();
        }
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

    private record Link(String id, String provider, String subject, Binding binding) {}
    record Binding(DirectoryMapping mapping, String stable, String account, String oid) {}
    private record Snapshot(String fingerprint, Set<String> groups) {}
    record Stored(LinkedUser user, MembershipEvidence evidence) {}
}
