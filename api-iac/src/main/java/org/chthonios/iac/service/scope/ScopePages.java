package org.chthonios.iac.service.scope;

import java.time.Instant;
import java.util.*;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.iac.service.*;
import org.chthonios.iac.service.ResourceAuthenticator.PageAuthority;
import org.chthonios.iac.service.controller.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;
import static org.chthonios.iac.service.scope.ScopePage.Coverage.*;

/** Lists the members of a scope that the caller may see. */
@Component
final class ScopePages {
    private final JdbcTemplate jdbc;
    private final ScopeCoordinator coordinator;
    private final BasisService bases;
    private final ScopeAuthority authority;
    private final ResourceAuthenticator authenticator;
    private final ResourceRegistry registry;
    private final ResourceRepository repository;
    private final ObjectMapper mapper;
    private final ScopeLimits limits;

    ScopePages(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeCoordinator coordinator,
               BasisService bases, ScopeAuthority authority, ResourceAuthenticator authenticator,
               ResourceRegistry registry, ResourceRepository repository, ObjectMapper mapper, ScopeLimits limits) {
        this.jdbc = jdbc;
        this.coordinator = coordinator;
        this.bases = bases;
        this.authority = authority;
        this.authenticator = authenticator;
        this.registry = registry;
        this.repository = repository;
        this.mapper = mapper;
        this.limits = limits;
    }

    /** Reads one page of a scope under a basis. The caller starts again if the basis, access or page size changes. */
    ScopePage read(String token, Address scope, Optional<String> cursor, int limit) throws RestartTraversal {
        if (limit < 1 || limit > limits.getPage()) throw new RestartTraversal();
        try {
            var key = ScopeCatalog.canonical(scope);
            var request = new Request(UUID.randomUUID().toString(), "enumerate", key, Optional.empty(), false);
            return coordinator.run(request, () -> {
                var view = authenticator.pageAuthority(limits.getWork());
                var access = AccessFingerprint.current(authority.epoch(), view.groups(), mapper);
                var basis = bases.observePage(token, key, view.authenticator());
                authority.require(key, "enumerate", view.authenticator());
                var stamp = basis.entries().stream().filter(s -> s.scope().equals(key)).findFirst().orElseThrow();
                var position = ScopeCursor.resume(jdbc, cursor, basis, key, limit, access);
                var page = scan(stamp, position, basis, limit, view, access);
                if (!Instant.now().isBefore(basis.expiresAt()) ||
                        !access.equals(AccessFingerprint.current(authority.epoch(), view.groups(), mapper)))
                    throw new RestartTraversal();
                return page;
            });
        } catch (Exception unavailable) {
            // The cause may include a hidden address or inaccessible dependency.
            throw new RestartTraversal();
        }
    }

    private record Member(String id, Address address) {}

    private ScopePage scan(Stamp stamp, ScopeCursor position, Basis basis, int limit,
                           PageAuthority view, AccessFingerprint access) throws Exception {
        var items = new ArrayList<MemberView>();
        while (true) {
            var batch = jdbc.query("""
                    select m.resource_id, r.api_version, r.kind_val, r.namespace_val, r.name_val
                    from scope_member m left join resources r on r.id=m.resource_id
                    where m.generation=? and m.resource_id>? order by m.resource_id limit ?
                    """, (rs, n) -> new Member(rs.getString(1), new Address(
                            new TypeKey(rs.getString(2), rs.getString(3)), rs.getString(4), rs.getString(5))),
                    stamp.generation(), position.lastScanned(), limits.getPage());
            for (var member : batch) {
                var visible = visible(member, view);
                if (visible.isPresent()) {
                    if (items.size() == limit) {
                        // Re-read this visible lookahead next time, including any untracked edits.
                        var handle = position.issue(jdbc, basis, stamp.scope(), limit, access);
                        return new ScopePage(items, Optional.of(handle), UNKNOWN);
                    }
                    items.add(visible.get());
                }
                position = new ScopeCursor(member.id(), position.omitted() || visible.isEmpty());
            }
            if (batch.size() < limits.getPage()) break;
        }
        try {
            authority.require(stamp.scope(), "coverage", view.authenticator());
            return new ScopePage(items, Optional.empty(), position.omitted() ? INCOMPLETE : COMPLETE);
        } catch (UnauthorisedAccessException | InvalidCredentialException denied) {
            return new ScopePage(items, Optional.empty(), UNKNOWN);
        }
    }

    private Optional<MemberView> visible(Member member, PageAuthority view) throws Exception {
        var key = member.address();
        var type = key.type();
        try {
            // Reject hidden rows before materialising content or consulting advice.
            for (String verb : List.of("get", "list")) {
                view.authenticator().authenticateResource(type.apiVersion(), type.kind(), key.namespace(), key.name(), verb);
            }
            var controller = controller(type, view);
            var get = controller.getResource(key.namespace(), key.name());
            var list = controller.listResource(repository.queryResource(type.apiVersion(), type.kind(), key.namespace(), key.name()));
            if (get == null || list == null) return Optional.empty();
            if (!member.id().equals(get.getId()) || !member.id().equals(list.getId())) throw new RestartTraversal();
            var result = MemberView.combine(mapper, mapper.valueToTree(get), mapper.valueToTree(list));
            if (!key.equals(result.address())) throw new RestartTraversal();
            return Optional.of(result);
        } catch (RestartTraversal restart) {
            throw restart;
        } catch (UnauthorisedAccessException | InvalidCredentialException denied) {
            return Optional.empty();
        }
    }

    // Exact classes only. Unknown decorators and arbitrary read actions cannot run in a snapshot.
    private static final Set<Class<?>> DECORATORS = Set.of(ResourceSchemaValidationController.class,
            ResourceLogPolicyController.class, ResourceLogPolicyBindingController.class, CryptographMutator.class,
            DocumentContentController.class, DocumentController.class, CloudEventDestinationController.class, ScopeController.class,
            AliasesController.class, CustomResourceDefinitionController.class, ResourcePublicationPolicyController.class,
            ResourcePublicationPolicyBindingController.class, RoleController.class, RoleBindingController.class,
            RouteCompiler.class, RuleSetCompiler.class, StoreAndForwardController.class, AsyncStoreAndForwardController.class);
    private static final Set<Class<?>> LEAVES = Set.of(NoopController.class, ResourceIndexPolicyController.class,
            CryptographController.class, ProducerController.class, TemplateController.class, RouteController.class,
            ExpressionController.class, PredicateController.class, RuleSessionController.class, RuleSetController.class);

    private ResourceController controller(TypeKey type, PageAuthority view) throws Exception {
        var api = type.apiVersion();
        var kind = type.kind();
        ResourceRegistry.confirmVerbSupported(view.cache(), api, kind, "get");
        ResourceRegistry.confirmVerbSupported(view.cache(), api, kind, "list");
        var root = registry.getController(api, kind);
        if (root.getClass() != RoleBasedAuthenticationController.class) throw new RestartTraversal();
        var chain = ((RoleBasedAuthenticationController) root).getDelegate();
        if (chain.getClass() == ResourceSchemaValidationController.class)
            chain = ((ResourceSchemaValidationController) chain).getDelegate();
        if (chain.getClass() == CustomResourceAdviceController.class) {
            // Never invoke a cached advice decision. Establish absence of read
            // actions in the transaction, then use the underlying storage chain.
            var crd = view.cache().getCustomResourceDefinition(api, kind);
            if (api.equals(ResourceRegistry.builtInApiVersion(kind)) ||
                    crd == null || !crd.getSpec().getVerbs().containsAll(List.of("get", "list"))) throw new RestartTraversal();
            var advice = crd.getSpec().getAdvice();
            if (advice != null && advice.stream().flatMap(a -> a.getVerbs().stream())
                    .anyMatch(v -> "get".equalsIgnoreCase(v) || "list".equalsIgnoreCase(v))) throw new RestartTraversal();
            chain = ((CustomResourceAdviceController) chain).getDelegate();
        }
        var leaf = chain;
        while (DECORATORS.contains(leaf.getClass())) leaf = ((DelegatingController) leaf).getDelegate();
        if (!LEAVES.contains(leaf.getClass()) || !kind.equals(leaf.getKind()) || !api.equals(leaf.getApiVersion()))
            throw new RestartTraversal();
        return new RoleBasedAuthenticationController(chain, view.authenticator());
    }
}
