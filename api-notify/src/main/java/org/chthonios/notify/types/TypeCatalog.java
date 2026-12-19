package org.chthonios.notify.types;

import org.chthonios.core.model.notify.TypeDefinition;
import org.chthonios.core.model.user.ChannelChoice;
import org.chthonios.notify.conf.NotifySettings;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The notification types of each realm: those configured at startup, with a realm administrator's overrides applied.
 * An override replaces a whole type for one realm, and may define a type the configuration lacks. Every lookup is
 * confined to the realm it names. Rejections carry fixed messages that never echo what was submitted.
 */
@Component
public class TypeCatalog {
    public static final Set<String> SEVERITIES = Set.of("info", "warning", "critical");
    public static final Set<String> TRANSPORTS = Set.of("mail", "sms", "im", "inbox");
    static final int MAX_DEFAULTS = 8;
    private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9-]{0,62}/[a-z][a-z0-9-]{0,62}");
    private static final Pattern PROVIDER = Pattern.compile("[a-z][a-z0-9-]{0,62}");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, Map<String, TypeDefinition>> configured;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final boolean postgres;

    public TypeCatalog(NotifySettings settings, @Qualifier("notifyJdbcTemplate") JdbcTemplate jdbc,
                       @Qualifier("notifyClock") Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
        postgres = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection ->
                "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName())));
        var all = new HashMap<String, Map<String, TypeDefinition>>();
        settings.realms().forEach((realm, config) -> {
            var types = new LinkedHashMap<String, TypeDefinition>();
            config.types().forEach((type, definition) -> {
                validate(type, definition);
                types.put(type, definition);
            });
            all.put(realm, Map.copyOf(types));
        });
        configured = Map.copyOf(all);
    }

    /** The policy for the type in the realm, if the realm has such a type. */
    public Optional<TypePolicy> find(String realm, String type) {
        return Optional.ofNullable(list(realm).get(type)).map(TypeCatalog::policy);
    }

    /** The realm's types, configured ones with overrides applied. */
    public Map<String, TypeDefinition> list(String realm) {
        var types = new LinkedHashMap<>(configured.getOrDefault(realm, Map.of()));
        jdbc.query("select type, definition from notify_type_overrides where realm = ?",
                rs -> {
                    types.put(rs.getString("type"), JSON.readValue(rs.getString("definition"), TypeDefinition.class));
                }, realm);
        return Map.copyOf(types);
    }

    /** Replace the type for the realm with the definition, recording who did it. */
    public void override(String realm, String type, TypeDefinition definition, String actor) {
        if (realm == null || realm.isBlank()) throw new IllegalArgumentException("Invalid realm");
        if (actor == null || actor.isBlank()) throw new IllegalArgumentException("Invalid actor");
        validate(type, definition);
        String text = JSON.writeValueAsString(definition);
        Timestamp now = Timestamp.from(clock.instant());
        if (postgres) {
            jdbc.update("insert into notify_type_overrides (realm, type, definition, updated_by, updated_at)"
                    + " values (?, ?, ?, ?, ?) on conflict (realm, type) do update set definition = excluded.definition,"
                    + " updated_by = excluded.updated_by, updated_at = excluded.updated_at",
                    realm, type, text, actor, now);
        } else {
            jdbc.update("merge into notify_type_overrides (realm, type, definition, updated_by, updated_at)"
                    + " key (realm, type) values (?, ?, ?, ?, ?)", realm, type, text, actor, now);
        }
    }

    /** Remove the realm's override of the type; false when it had none. */
    public boolean clear(String realm, String type) {
        return jdbc.update("delete from notify_type_overrides where realm = ? and type = ?", realm, type) > 0;
    }

    private static void validate(String type, TypeDefinition definition) {
        if (type == null || !TYPE.matcher(type).matches()) throw new IllegalArgumentException("Invalid type name");
        if (definition == null) throw new IllegalArgumentException("Missing type definition");
        definition.defaults().forEach((severity, channels) -> {
            severity(severity);
            parse(channels);
        });
        definition.floors().forEach((severity, transports) -> {
            severity(severity);
            if (transports == null || !TRANSPORTS.containsAll(transports)) {
                throw new IllegalArgumentException("Unknown transport in floor");
            }
        });
    }

    private static void severity(String severity) {
        if (!SEVERITIES.contains(severity)) throw new IllegalArgumentException("Unknown severity");
    }

    private static List<ChannelChoice> parse(List<String> entries) {
        if (entries == null || entries.size() > MAX_DEFAULTS) throw new IllegalArgumentException("Invalid default channels");
        var seen = new HashSet<ChannelChoice>();
        var channels = new ArrayList<ChannelChoice>();
        for (String entry : entries) {
            if (entry == null) throw new IllegalArgumentException("Invalid default channel");
            int colon = entry.indexOf(':');
            String transport = colon < 0 ? entry : entry.substring(0, colon);
            String provider = colon < 0 ? null : entry.substring(colon + 1);
            if (!TRANSPORTS.contains(transport)) throw new IllegalArgumentException("Unknown transport in defaults");
            if (provider != null && !PROVIDER.matcher(provider).matches()) {
                throw new IllegalArgumentException("Invalid provider in defaults");
            }
            var choice = new ChannelChoice(transport, provider);
            if (!seen.add(choice)) throw new IllegalArgumentException("Duplicate default channel");
            channels.add(choice);
        }
        return List.copyOf(channels);
    }

    private static TypePolicy policy(TypeDefinition definition) {
        var defaults = new HashMap<String, List<ChannelChoice>>();
        definition.defaults().forEach((severity, entries) -> defaults.put(severity, parse(entries)));
        return new TypePolicy(Map.copyOf(defaults), definition.floors());
    }
}
