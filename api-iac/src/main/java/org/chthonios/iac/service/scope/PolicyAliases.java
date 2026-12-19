package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.model.core.AliasesSpec;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.chthonios.iac.service.scope.ScopeCatalog.SCOPE;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** A spelling is meaningful only within its own API. Stored image kinds are already resolved. */
record PolicyAliases(JdbcTemplate jdbc, ScopeLimits limits) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** The initial import and marker share one transaction and the configuration fence. */
    void initialize() {
        if (jdbc.update("update scope_runtime set aliases_ready=true where singleton=1 and not aliases_ready") == 0) return;
        String cursor = null;
        while (true) {
            var page = cursor == null
                    ? jdbc.queryForList("""
                            select id,spec from resources where api_version=? and kind='aliases' order by id limit ?
                            """, SCOPE.apiVersion(), limits.getPage())
                    : jdbc.queryForList("""
                            select id,spec from resources where api_version=? and kind='aliases' and id>? order by id limit ?
                            """, SCOPE.apiVersion(), cursor, limits.getPage());
            if (page.isEmpty()) return;
            for (var row : page) {
                cursor = (String) row.get("id");
                insert(cursor, JSON.readValue((byte[]) row.get("spec"), AliasesSpec.class));
            }
        }
    }

    private static boolean alias(Image image) {
        var type = image.address().type();
        return SCOPE.apiVersion().equals(type.apiVersion()) && type.kind().equalsIgnoreCase("Aliases");
    }

    /** Keep the old spelling available through every pre-commit policy check. */
    void stage(ScopeOperation operation, Change change) {
        change.before().filter(PolicyAliases::alias).ifPresent(old -> operation.stagePolicy(() ->
                jdbc.update("delete from scope_policy_alias where resource_id=?", old.id())));
        change.after().filter(PolicyAliases::alias).ifPresent(next -> operation.stagePolicy(() -> {
            var spec = JSON.treeToValue(next.body().path("spec"), AliasesSpec.class);
            require(spec.names.size() <= limits.getWork(), "Policy alias work limit");
            insert(next.id(), spec);
        }));
    }

    private void insert(String id, AliasesSpec spec) {
        String canonical = spec.kind.toLowerCase(Locale.ROOT);
        var names = spec.names.stream().map(name -> name.toLowerCase(Locale.ROOT)).distinct().toList();
        jdbc.batchUpdate("""
                insert into scope_policy_alias(api_version,spelling,resource_id,canonical_kind) values(?,?,?,?)
                """, names, limits.getPage(), (statement, alias) -> {
            statement.setString(1, spec.apiVersion);
            statement.setString(2, alias);
            statement.setString(3, id);
            statement.setString(4, canonical);
        });
    }

    /** Returns the canonical kind for a spelling used in a policy. Refuses an ambiguous one. */
    String resolve(TypeKey type, WorkBudget work) {
        work.charge(1);
        // The index supplies both extrema even for many identical declarations.
        String range = "select canonical_kind from scope_policy_alias where api_version=? and spelling=? order by canonical_kind ";
        var first = jdbc.queryForList(range + "asc limit 1", String.class, type.apiVersion(), type.kind());
        if (first.isEmpty()) return type.kind();
        var last = jdbc.queryForList(range + "desc limit 1", String.class, type.apiVersion(), type.kind());
        require(first.equals(last), "Ambiguous kind alias");
        return first.getFirst();
    }
}
