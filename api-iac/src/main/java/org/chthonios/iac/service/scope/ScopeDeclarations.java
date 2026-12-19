package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceRegistry;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import static org.chthonios.iac.service.scope.ScopeDefinition.*;
import static org.chthonios.iac.service.scope.ScopePredicate.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** The only conversion from authored declarations to trusted private catalog images. */
@Component
public final class ScopeDeclarations {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ResourceRegistry registry;
    private final IndexTrust trust;
    private final ScopeLimits limits;

    ScopeDeclarations(ResourceRegistry registry, IndexTrust trust, ScopeLimits limits) {
        this.registry = registry;
        this.trust = trust;
        this.limits = limits;
    }

    private static <T> List<T> list(List<T> values) { return values == null ? List.of() : values; }

    private static <E extends Enum<E>> E symbol(Class<E> type, String text) {
        for (E value : type.getEnumConstants()) {
            StringBuilder wire = new StringBuilder();
            for (String word : value.name().split("_"))
                wire.append(word.charAt(0)).append(word.substring(1).toLowerCase(Locale.ROOT));
            if (wire.toString().equals(text)) return value;
        }
        throw new IllegalArgumentException("Unknown scope symbol");
    }

    /** Returns the canonical address of a referenced scope. */
    static Address address(ResourceScopeSpec.Ref ref) {
        ScopeTypes.exact(ref.name());
        return ScopeCatalog.canonical(new Address(new TypeKey(ref.apiVersion(), ref.kind()), ref.namespace(), ref.name()));
    }

    private static List<Address> addresses(List<ResourceScopeSpec.Ref> refs) {
        return refs.stream().map(ScopeDeclarations::address).toList();
    }

    private static Rule rule(ResourceScopeSpec.Rule rule) {
        return new Rule(new TypeKey(rule.apiVersion(), rule.kind()), rule.namespaces(),
                list(rule.predicates()).stream().map(p -> new ScopePredicate(symbol(Source.class, p.source()),
                        p.key(), symbol(Scalar.class, p.scalar()), symbol(Operator.class, p.operator()),
                        list(p.operands()))).toList());
    }

    private static ScopeDefinition definition(ResourceScopeSpec spec) {
        var operations = new ArrayList<Operation>();
        if (spec.select() != null) operations.add(new Select(spec.select().rules().stream()
                .map(ScopeDeclarations::rule).toList()));
        if (spec.union() != null) operations.add(new Union(addresses(spec.union().inputs())));
        if (spec.intersection() != null) operations.add(new Intersection(addresses(spec.intersection().inputs())));
        var exclusion = spec.exclusion();
        if (exclusion != null) operations.add(new Exclusion(address(exclusion.base()), addresses(exclusion.exclusions())));
        var join = spec.reference();
        if (join != null) {
            var type = join.targetType();
            operations.add(new Reference(rule(join.source()), join.sourceIndex(), address(join.targetScope()),
                    new TypeKey(type.apiVersion(), type.kind()), join.targetNamespace(),
                    join.targetIndex() == null ? new QualifiedName() : new IndexedValue(join.targetIndex())));
        }
        require(operations.size() == 1, "Expected one operation");
        return new ScopeDefinition(operations.getFirst(), list(spec.sensitivity()).stream().map(s ->
                new Sensitivity(new TypeKey(s.apiVersion(), s.kind()), list(s.paths()), list(s.indexes()))).toList());
    }

    private static PolicyRule.State state(ResourceScopePolicyBindingSpec.State state) {
        var presence = state == null || state.presence() == null ? PolicyRule.Presence.ANY
                : symbol(PolicyRule.Presence.class, state.presence());
        return new PolicyRule.State(presence, state == null ? List.of() : list(state.fields()).stream().map(field ->
                new PolicyRule.Field(field.path(), symbol(Scalar.class, field.scalar()),
                        symbol(Operator.class, field.operator()), list(field.operands()))).toList());
    }

    private static Image authored(Address key, Object spec) {
        return switch (spec) {
            case ResourceScopeSpec value -> ScopeCatalog.compiled(key, definition(value),
                    Boolean.TRUE.equals(value.selectAcrossNamespaces()));
            case ResourceScopeBindingSpec value -> {
                require((value.recipient() == null) != (value.namespace() == null), "Expected one recipient");
                var source = address(value.source());
                boolean follows = Boolean.TRUE.equals(value.follows()), onward = Boolean.TRUE.equals(value.onward());
                yield ScopeCatalog.binding(key, value.recipient() == null
                        ? ScopeGrant.namespace(source, value.namespace(), follows, onward)
                        : new ScopeGrant(source, address(value.recipient()), follows, onward));
            }
            case ResourceScopePolicySpec value -> ScopeCatalog.policy(key, new ScopePolicy(addresses(value.required())));
            case ResourceScopePolicyBindingSpec value -> {
                var ref = value.policy();
                var policy = ScopeCatalog.policyAddress(new Address(new TypeKey(ref.apiVersion(), ref.kind()),
                        ref.namespace(), ref.name()), ScopeCatalog.POLICY);
                yield ScopeCatalog.policyBinding(key, new ScopePolicy.Binding(policy, value.rules().stream().map(r ->
                        new PolicyRule(r.verb(), new TypeKey(r.target().apiVersion(), r.target().kind()),
                                r.namespace(), Objects.requireNonNullElse(r.name(), "*"),
                                state(r.before()), state(r.after()))).toList()));
            }
            default -> throw new IllegalArgumentException("Unknown scope declaration");
        };
    }

    /** Refuses a malformed scope declaration. */
    public static void validate(Resource declaration) throws BadRequestException {
        try {
            var metadata = declaration.getMetadata();
            authored(new Address(new TypeKey(declaration.apiVersion, declaration.kind),
                    metadata.getNamespace(), metadata.getName()), declaration.getSpec());
        } catch (RuntimeException malformed) {
            throw new BadRequestException("Invalid scope declaration");
        }
    }

    // Never resolve a deleted scope against current producers. It must remain repairable
    // even after a referenced kind or index has been removed.
    private Image convert(Image image, boolean after, RepositoryParticipation writer) throws Exception {
        var key = image.address();
        var type = switch (key.type().kind()) {
            case "ResourceScope" -> ResourceScope.class;
            case "ResourceScopeBinding" -> ResourceScopeBinding.class;
            case "ResourceScopePolicy" -> ResourceScopePolicy.class;
            case "ResourceScopePolicyBinding" -> ResourceScopePolicyBinding.class;
            default -> throw new BadRequestException("Expected canonical declaration kind");
        };
        var spec = JSON.treeToValue(image.body(), type).getSpec();
        if (!after || !(spec instanceof ResourceScopeSpec scope)) return authored(key, spec);
        var plan = definition(scope);
        var types = new HashMap<TypeKey,Boolean>();
        var budget = new WorkBudget(limits.getWork());
        budget.sensitivity(plan);
        for (var rule : CandidateIndex.direct(plan)) {
            budget.charge(1L + rule.namespaces().size());
            for (var predicate : rule.predicates()) budget.charge(1L + predicate.operands().size());
            types.merge(rule.type(), rule.predicates().stream().anyMatch(p -> p.source() == Source.INDEX), Boolean::logicalOr);
        }
        if (plan.operation() instanceof Reference ref) {
            types.put(ref.source().type(), true);
            types.merge(ref.targetType(), ref.end() instanceof IndexedValue, Boolean::logicalOr);
        }
        for (var field : plan.sensitivity()) types.merge(field.type(), !field.indexes().isEmpty(), Boolean::logicalOr);
        var schema = new HashMap<TypeKey,Map<String,Scalar>>();
        for (var entry : types.entrySet()) {
            var requested = entry.getKey();
            var canonical = new TypeKey(requested.apiVersion(), registry.getCanonicalKind(requested.kind()));
            require(Resource.class.isAssignableFrom(registry.getResourceType(canonical.apiVersion(), canonical.kind())),
                    "Expected registered resource");
            registry.confirmVerbSupported(canonical.apiVersion(), canonical.kind(), "get");
            if (entry.getValue()) schema.put(canonical, writer.indexFields(canonical, trust, limits));
            else schema.putIfAbsent(canonical, Map.of());
        }
        return ScopeCatalog.compiled(key, new ScopeCompiler(registry, schema).compile(plan),
                Boolean.TRUE.equals(scope.selectAcrossNamespaces()));
    }

    /** Converts a declaration change to its compiled form. */
    Change compile(Change change, RepositoryParticipation writer) throws Exception {
        try {
            var before = change.before().isEmpty() ? null : convert(change.before().get(), false, writer);
            var after = change.after().isEmpty() ? null : convert(change.after().get(), true, writer);
            return new Change(change.verb(), Optional.ofNullable(before), Optional.ofNullable(after));
        } catch (IllegalArgumentException | NullPointerException | tools.jackson.core.JacksonException malformed) {
            throw new BadRequestException("Invalid scope declaration");
        }
    }
}
