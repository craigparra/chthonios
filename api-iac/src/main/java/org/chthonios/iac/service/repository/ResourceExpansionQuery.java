package org.chthonios.iac.service.repository;

import org.apache.commons.lang3.ObjectUtils;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.model.core.GlobalResource;
import org.chthonios.iac.model.core.ResourceIndexExpansion;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Executes one set lookup per hop. Only visible IDs may participate in the next lookup. */
@Component
public class ResourceExpansionQuery {
    private final JdbcTemplate jdbc;
    private final ResourceAuthenticator authenticator;

    private final JdbcTransactionManager transactions;

    ResourceExpansionQuery(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, @Lazy ResourceAuthenticator authenticator) {
        this.jdbc = jdbc;
        this.transactions = new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource()));
        this.authenticator = authenticator;
    }

    /** Lists resources together with those they relate to, in one repeatable-read transaction. */
    public ResourceList execute(DatabaseResourceRepository repository, String version, String kind, String namespace,
                                String seedName, ResourceSelectors selectors, int offset, int limit) throws Exception {
        // The service may have several data sources and no default transaction manager.
        var definition = new DefaultTransactionDefinition();
        definition.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var transaction = transactions.getTransaction(definition);
        ResourceList result;
        try {
            result = query(repository, version, kind, namespace, seedName, selectors, offset, limit);
        } catch (Exception | Error failure) {
            transactions.rollback(transaction);
            throw failure;
        }
        transactions.commit(transaction);
        return result;
    }

    private ResourceList query(DatabaseResourceRepository repository, String version, String kind, String namespace,
                               String seedName, ResourceSelectors selectors, int offset, int limit) throws Exception {
        var request = selectors.getExpansion();
        request.validate();
        if (ObjectUtils.isNotEmpty(selectors.getLabelSelectors()) ||
                ObjectUtils.isNotEmpty(selectors.getFieldSelectors())) {
            throw new BadRequestException("Expansion seeds require database-evaluated where filters.");
        }
        if (offset < 0 || limit < 0) throw new BadRequestException("offset and limit must be nonnegative.");

        var registry = repository.resourceRegistry;
        var cache = registry.getResourceLocalCache();
        var apiVersion = version == null || version.isBlank() ? registry.getApiVersion(kind) : version;
        var policyKey = cache.getResourceIndexPolicyName(apiVersion, kind);
        var policy = policyKey == null ? null : cache.getResourceIndexPolicy(policyKey);
        var spec = policy == null ? null : policy.getSpec();
        ResourceIndexExpansion relation = null;
        if (spec != null && spec.getExpansions() != null) {
            spec.validateExpansions();
            relation = spec.getExpansions().stream().filter(r -> request.name().equals(r.name())).findFirst().orElse(null);
        }
        if (relation == null) throw new BadRequestException("Unknown expansion " + request.name() + " for " + apiVersion + "/" + kind);

        String scope = "select r.id, r.name_val, r.namespace_val from resources r where r.api_version = ? and r.kind = ?";
        var scopeArgs = new ArrayList<Object>(List.of(apiVersion, kind.toLowerCase(Locale.ROOT)));
        if (namespace != null) {
            scope += " and r.namespace = ?";
            scopeArgs.add(namespace.toLowerCase(Locale.ROOT));
        }

        var seedArgs = new ArrayList<>(scopeArgs);
        String seed = scope;
        if (seedName != null) {
            seed += " and r.name = ?";
            seedArgs.add(seedName.toLowerCase(Locale.ROOT));
        }
        seed += repository.getWhereClauseConditions(selectors, policyKey);
        seedArgs.addAll(List.of(repository.getWhereClauseVariables(selectors, policyKey)));
        var candidates = jdbc.queryForList(seed, seedArgs.toArray());

        var from = spec.expansionColumn(relation.from());
        var to = spec.expansionColumn(relation.to());
        var guard = relation.when() == null ? "" : " and p." + spec.expansionColumn(relation.when()) + " = true";
        var hop = scope + " and r." + to + " in (select p." + from + " from resources p where p.id = any (?)" + guard + ")";
        var reached = new HashSet<String>();
        var seen = new HashSet<String>();
        var global = GlobalResource.class.isAssignableFrom(registry.getResourceType(apiVersion, kind));
        for (int depth = 0; ; depth++) {
            var frontier = visibleIds(candidates, seen, apiVersion, kind, global, namespace != null);
            reached.addAll(frontier);
            if (depth == request.depth() || frontier.isEmpty()) break;
            var hopArgs = new ArrayList<>(scopeArgs);
            hopArgs.add(new SqlArrayValue("varchar", frontier.toArray()));
            candidates = jdbc.queryForList(hop, hopArgs.toArray());
        }

        if (offset >= reached.size() || limit == 0) {
            return repository.toResourceList(List.of(), 0, offset, reached.size());
        }
        var rows = jdbc.queryForList("""
                select r.id, api_version, kind, kind_val, namespace, namespace_val, name, name_val, labels, annotations, spec
                from resources r where r.id = any (?)
                """ + repository.getOrderByClause(selectors, policyKey) + ", r.id limit ? offset ?",
                new SqlArrayValue("varchar", reached.toArray()), limit, offset);
        return repository.toResourceList(repository.mapResources(rows), rows.size(), offset, reached.size());
    }

    private List<String> visibleIds(List<Map<String, Object>> candidates, Set<String> seen, String version,
                                    String kind, boolean global, boolean strict) throws Exception {
        var frontier = new ArrayList<String>();
        for (var row : candidates) {
            var id = row.get("id").toString();
            if (!seen.add(id)) continue;
            try {
                authenticator.authenticateResource(version, kind, global ? "default" : row.get("namespace_val").toString(),
                        row.get("name_val").toString(), "list");
                frontier.add(id);
            } catch (InvalidCredentialException | UnauthorisedAccessException denied) {
                if (strict) throw denied;
            }
        }
        return frontier;
    }
}
