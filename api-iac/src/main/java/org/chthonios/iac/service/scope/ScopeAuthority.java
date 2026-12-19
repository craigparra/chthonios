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

/** Checks the caller's permission to use and manage scopes. */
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

    /** Returns the caller's permissions, fixed for one operation. */
    ResourceAuthenticator operationView(String verb) throws Exception {
        fences.acquire(Set.of());
        return authenticator.operationAuthority(limits.getWork(), verb);
    }

    /** Requires permission to use a verb on a scope. */
    void require(Address scope, String verb) throws Exception {
        require(scope, verb, operationView(verb));
    }

    /**
     * Requires permission to use a verb on a scope and on the inputs it depends on, with the given view. The same
     * error hides a missing scope.
     */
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

    /** Returns the address of a scope by its ID. */
    Address address(UUID id) {
        return jdbc.queryForObject("select namespace,name from scope_instance where instance=?",
                (rs, i) -> new Address(ScopeCatalog.SCOPE, rs.getString(1), rs.getString(2)), id);
    }

    // Discovery of declarations is independent of activity observation and readiness.
    /** Requires permission to get every scope in a list, without revealing which is missing. */
    void discover(List<Address> endpoints) throws Exception {
        var view = authenticator.authorityView(limits.getWork());
        try {
            for (Address endpoint : endpoints) check(view, endpoint, "get");
        } catch (InvalidCredentialException | UnauthorisedAccessException denied) {
            throw unavailable();
        }
    }

    /** Returns the error for an input that is missing or that the caller may not read. */
    static UnauthorisedAccessException unavailable() {
        return new UnauthorisedAccessException("Unavailable scope input");
    }

    /** Requires permission to use a verb on a resource, from the caller's current roles. */
    void administer(Address target, String verb) throws Exception {
        check(authenticator.authorityView(limits.getWork()), target, verb);
    }

    private void check(ResourceAuthenticator view, Address target, String verb) throws Exception {
        view.authenticateResource(target.type().apiVersion(), target.type().kind(),
                target.namespace(), target.name(), verb);
    }

    /** Requires permission to select across namespaces, and returns who approved it. */
    String approval(Address target) throws Exception {
        administer(target, "selectAcrossNamespaces");
        return actor();
    }

    /** Returns the name of the caller, for recording who approved a scope. */
    String actor() {
        var headers = ThreadLocalState.headers.get();
        String cryptograph = headers.get(IAM_CRYPTOGRAPH);
        if (cryptograph != null) return "cryptograph:" + cryptograph;
        String details = headers.get(IAM_AUTH_DETAILS);
        return details == null || details.isEmpty() ? "system:unauthenticated"
                : new ObjectMapper().readValue(details, AuthenticationDetails.class).name();
    }

    // A conservative shared IAC domain. These changes never alter a collection revision.
    /** Returns the ID of the current access rules, which changes when roles or related resources do. */
    UUID epoch() {
        return jdbc.queryForList("select epoch from scope_access_epoch where context_key='iac'", UUID.class)
                .stream().findFirst().orElse(new UUID(0, 0));
    }

    /** Returns whether a resource affects who may do what. A namespace does so only when it has a parent. */
    static boolean changesAuthority(Image image) {
        var type = image.address().type();
        // A plain namespace adds no inherited authority.
        return affectsAccess(type) && (!type.kind().equalsIgnoreCase("Namespace")
                || image.metadata("annotations", org.chthonios.iac.model.core.Resource.Annotations.PARENT) != null);
    }

    /** Returns whether resources of a type can affect access. */
    static boolean affectsAccess(TypeKey type) {
        return switch ((type.apiVersion() + "/" + type.kind()).toLowerCase(Locale.ROOT)) {
            case "iac.chthonios.org/v1/apigroup", "iac.chthonios.org/v1/namespace", "iac.chthonios.org/v1/aliases",
                 "iac.chthonios.org/v1/customresourcedefinition", "iac.chthonios.org/v1/cryptograph",
                 "rbac.chthonios.org/v1/role", "rbac.chthonios.org/v1/rolebinding" -> true;
            default -> false;
        };
    }

    /** Starts a new access epoch after a change to a type that affects access. */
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
