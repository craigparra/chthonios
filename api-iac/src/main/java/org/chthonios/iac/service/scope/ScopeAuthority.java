package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.core.bus.Headers.IAM_CRYPTOGRAPH;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

@Component
final class ScopeAuthority {
    private final JdbcTemplate jdbc;
    private final ScopeGraph graph;
    private final ResourceAuthenticator authenticator;
    private final ScopeFences fences;
    private final ScopeLimits limits;

    ScopeAuthority(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeGraph graph,
                   ResourceAuthenticator authenticator, ScopeFences fences, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.graph = graph;
        this.authenticator = authenticator;
        this.fences = fences;
        this.limits = limits;
    }

    ResourceAuthenticator operationView(String verb) throws Exception {
        fences.acquire(Set.of());
        return authenticator.operationAuthority(limits.getWork(), verb);
    }

    void require(Address scope, String verb) throws Exception {
        require(scope, verb, operationView(verb));
    }

    void require(Address scope, String verb, ResourceAuthenticator view) throws Exception {
        fences.acquire(Set.of());
        var key = ScopeCatalog.canonical(scope);
        try {
            check(view, key, verb);
            if (!"observe".equals(verb)) check(view, key, "observe");
            var instances = jdbc.queryForList("""
                    select i.instance from scope_instance i join scope_definition d on d.instance=i.instance
                    where api_version=? and kind=? and namespace=? and name=? and eligible
                    """, UUID.class, key.type().apiVersion(), key.type().kind(), key.namespace(), key.name());
            if (instances.isEmpty()) throw new UnauthorisedAccessException();
            for (UUID id : graph.dependencies(instances.getFirst())) {
                var dependency = address(id);
                if (dependency.equals(key)) continue;
                check(view, dependency, "observe");
                if (verb.equals("coverage")) check(view, dependency, verb);
            }
        } catch (UnauthorisedAccessException denied) {
            throw new UnauthorisedAccessException("Scope access denied");
        }
    }

    Address address(UUID id) {
        return jdbc.queryForObject("select namespace,name from scope_instance where instance=?",
                (rs, i) -> new Address(ScopeCatalog.SCOPE, rs.getString(1), rs.getString(2)), id);
    }

    // Discovery of declarations is independent of activity observation and readiness.
    void discover(List<Address> endpoints) throws Exception {
        var view = authenticator.authorityView(limits.getWork());
        try {
            for (Address endpoint : endpoints) check(view, endpoint, "get");
        } catch (InvalidCredentialException | UnauthorisedAccessException denied) {
            throw unavailable();
        }
    }

    static UnauthorisedAccessException unavailable() {
        return new UnauthorisedAccessException("Unavailable scope input");
    }

    void administer(Address target, String verb) throws Exception {
        check(authenticator.authorityView(limits.getWork()), target, verb);
    }

    private void check(ResourceAuthenticator view, Address target, String verb) throws Exception {
        view.authenticateResource(target.type().apiVersion(), target.type().kind(),
                target.namespace(), target.name(), verb);
    }

    String approval(Address target) throws Exception {
        administer(target, "selectAcrossNamespaces");
        return actor();
    }

    String actor() {
        var headers = ThreadLocalState.headers.get();
        String cryptograph = headers.get(IAM_CRYPTOGRAPH);
        if (cryptograph != null) return "cryptograph:" + cryptograph;
        String details = headers.get(IAM_AUTH_DETAILS);
        return details == null || details.isEmpty() ? "system:unauthenticated"
                : new ObjectMapper().readValue(details, AuthenticationDetails.class).name();
    }

    // A conservative shared IAC domain. These changes never alter a collection revision.
    UUID epoch() {
        return jdbc.queryForList("select epoch from scope_access_epoch where context_key='iac'", UUID.class)
                .stream().findFirst().orElse(new UUID(0, 0));
    }

    static boolean changesAuthority(Image image) {
        var type = image.address().type();
        // A plain namespace adds no inherited authority.
        return affectsAccess(type) && (!type.kind().equalsIgnoreCase("Namespace")
                || image.metadata("annotations", org.chthonios.iac.model.core.Resource.Annotations.PARENT) != null);
    }

    static boolean affectsAccess(TypeKey type) {
        return switch ((type.apiVersion() + "/" + type.kind()).toLowerCase(Locale.ROOT)) {
            case "iac.chthonios.org/v1/apigroup", "iac.chthonios.org/v1/namespace", "iac.chthonios.org/v1/aliases",
                 "iac.chthonios.org/v1/customresourcedefinition", "iac.chthonios.org/v1/cryptograph",
                 "rbac.chthonios.org/v1/role", "rbac.chthonios.org/v1/rolebinding" -> true;
            default -> false;
        };
    }

    void changed(TypeKey type) {
        if (!affectsAccess(type)) return;
        fences.acquire(Set.of());
        var epoch = UUID.randomUUID();
        if (jdbc.update("update scope_access_epoch set epoch=? where context_key='iac'", epoch) == 0) {
            jdbc.update("insert into scope_access_epoch values ('iac',?)", epoch);
        }
    }

    private record Contribution(UUID source, UUID revision, String namespace, boolean eligible, boolean forwardable) {}

    /** Compute both local validity and permission to cross another boundary.
     * A local edge carries the full restriction forward, even through multiple hops. */
    void refresh(List<UUID> order) {
        for (UUID id : order) {
            String owner = address(id).namespace();
            int expected = jdbc.queryForObject("select input_count from scope_definition where instance=?", Integer.class, id);
            var inputs = jdbc.query("""
                    select i.instance,i.definition,i.namespace,d.eligible,d.forwardable
                    from scope_dependency e join scope_instance i on i.instance=e.upstream
                    join scope_definition d on d.instance=i.instance where e.downstream=? limit ?
                    """, (rs, n) -> new Contribution(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                    rs.getString(3), rs.getBoolean(4), rs.getBoolean(5)), id, limits.getInput() + 1L);
            boolean eligible = inputs.size() == expected;
            boolean forwardable = true;
            for (var input : inputs) {
                eligible &= input.eligible();
                forwardable &= input.forwardable();
                if (!owner.equals(input.namespace())) {
                    var grants = jdbc.queryForList("""
                            select onward from scope_grant where upstream=? and recipient_namespace=?
                            and (downstream is null or downstream=?) and (follows or revision=?) limit ?
                            """, Boolean.class, input.source(), owner, id, input.revision(), limits.getBucket() + 1L);
                    ScopeTypes.require(grants.size() <= limits.getBucket(), "Scope grant limit");
                    eligible &= input.forwardable() && !grants.isEmpty();
                    forwardable &= grants.contains(true);
                }
            }
            jdbc.update("update scope_definition set eligible=?,forwardable=? where instance=?",
                    eligible, eligible && forwardable, id);
            if (!eligible) ScopeStore.invalidate(jdbc,id);
        }
    }
}
