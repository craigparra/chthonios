package org.chthonios.iac.service.scope;

import java.util.*;
import org.chthonios.iac.model.core.AliasesSpec;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.POJONode;
import static org.chthonios.iac.service.scope.ScopeCatalog.*;
import static org.chthonios.iac.service.scope.ScopeTypes.*;

/** All reads, including empty buckets, share the coordinator's configuration fence. */
record PolicyIndex(JdbcTemplate jdbc, ScopeLimits limits, ScopeCoordinator coordinator, ScopeAuthority authority) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private record Input(Address scope, UUID instance) {}
    private static String lower(String value) { return value.toLowerCase(Locale.ROOT); }

    void stage(Change change, Address key) throws Exception {
        var op = coordinator.current();
        authority.administer(key, change.verb());
        boolean policy = key.type().equals(POLICY);
        if (change.after().isEmpty()) {
            op.stagePolicy(() -> require(jdbc.update(policy
                    ? "delete from scope_policy where namespace=? and name=?"
                    : "delete from scope_policy_binding where namespace=? and name=?",
                    key.namespace(), key.name()) == 1, "Missing policy declaration"));
            return;
        }
        Object value = ((POJONode) change.after().get().body()).getPojo();
        boolean update = change.before().isPresent();
        // Metadata-only edits must not rebind an identity lost to deletion.
        if (update && change.before().get().body().equals(change.after().get().body())) return;
        if (policy) {
            var inputs = ((ScopePolicy) value).required();
            require(inputs.size() <= limits.getInput(), "Policy input limit");
            var scopes = inputs.stream().map(ScopeCatalog::canonical).distinct().toList();
            require(inputs.size() == scopes.size(), "Duplicate required scope");
            authority.discover(scopes);
            op.stagePolicy(() -> install(key, scopes, update));
        } else {
            var binding = (ScopePolicy.Binding) value;
            var ref = policyAddress(binding.policy(), POLICY);
            require(ref.namespace().isEmpty() || ref.namespace().equals(key.namespace()), "Expected local or global policy");
            authority.discover(List.of(ref));
            require(binding.rules().size() <= limits.getInput(), "Policy rule limit");
            var work = new WorkBudget(limits.getWork());
            var aliases = aliases(work);
            var rules = binding.rules().stream().map(rule -> compile(key, rule, aliases, work)).toList();
            op.stagePolicy(() -> bind(key, ref, rules, update));
        }
    }

    private void install(Address key, List<Address> scopes, boolean update) {
        var inputs = new ArrayList<Input>();
        for (var scope : scopes) {
            var ids = jdbc.queryForList("""
                    select instance from scope_instance where api_version=? and kind=? and namespace=? and name=?
                    """, UUID.class, SCOPE.apiVersion(), SCOPE.kind(), scope.namespace(), scope.name());
            require(!ids.isEmpty(), "Unavailable scope input");
            inputs.add(new Input(scope, ids.getFirst()));
        }
        String data = JSON.writeValueAsString(inputs);
        if (update) {
            require(jdbc.update("update scope_policy set inputs=? where namespace=? and name=?",
                    data, key.namespace(), key.name()) == 1, "Missing policy");
        } else {
            jdbc.update("insert into scope_policy(instance,namespace,name,inputs) values(?,?,?,?)",
                    UUID.randomUUID(), key.namespace(), key.name(), data);
        }
    }

    private void bind(Address key, Address ref, List<PolicyRule> rules, boolean update) {
        var ids = jdbc.queryForList("select instance from scope_policy where namespace=? and name=?",
                UUID.class, ref.namespace(), ref.name());
        require(!ids.isEmpty(), "Unavailable policy input");
        if (update) require(jdbc.update("delete from scope_policy_binding where namespace=? and name=?",
                key.namespace(), key.name()) == 1, "Missing policy binding");
        UUID id = UUID.randomUUID();
        jdbc.update("insert into scope_policy_binding(instance,namespace,name,policy) values(?,?,?,?)",
                id, key.namespace(), key.name(), ids.getFirst());
        for (var rule : rules) {
            var type = rule.target();
            jdbc.update("""
                    insert into scope_policy_bucket(api_version,kind,verb,namespace,target_name,rule_id,binding,compiled)
                    values(?,?,?,?,?,?,?,?)
                    """, type.apiVersion(), type.kind(), rule.verb(), rule.namespace(), rule.name(), UUID.randomUUID(),
                    id, JSON.writeValueAsString(rule));
            require(jdbc.queryForList("""
                    select rule_id from scope_policy_bucket where api_version=? and kind=? and verb=?
                    and namespace=? and target_name=? limit ?
                    """, UUID.class, type.apiVersion(), type.kind(), rule.verb(), rule.namespace(), rule.name(),
                    limits.getBucket() + 1L).size() <= limits.getBucket(), "Policy bucket limit");
        }
    }

    private static String pattern(String value) {
        if (!"*".equals(value)) exact(value);
        return value;
    }

    private static PolicyRule compile(Address key, PolicyRule rule, Map<TypeKey,String> aliases, WorkBudget work) {
        rule.charge(work);
        String ns = rule.namespace();
        if (ns == null) {
            require(!key.namespace().isEmpty(), "Global binding requires explicit namespace");
            ns = key.namespace();
        }
        if (!ns.equals("*")) ns = lower(namespace(ns));
        require(key.namespace().isEmpty() || key.namespace().equals(ns), "Expected local namespace");
        String api = pattern(rule.target().apiVersion());
        String kind = lower(pattern(rule.target().kind()));
        if (!kind.equals("*")) {
            require(!api.equals("*"), "Explicit kinds require qualified API versions");
            var type = new TypeKey(api, kind);
            require(!administrative(type), "Administrative target");
            kind = aliases.getOrDefault(type, kind);
            require(!administrative(new TypeKey(api, kind)), "Administrative target");
        }
        return new PolicyRule(lower(pattern(rule.verb())), new TypeKey(api, kind), ns,
                lower(pattern(Objects.requireNonNullElse(rule.name(), "*"))), rule.before(), rule.after());
    }

    // Qualified, transaction-local aliases. Never borrow a same-spelled alias from another API.
    Map<TypeKey,String> aliases(WorkBudget work) {
        var specs = new HashMap<String,AliasesSpec>();
        for (var row : jdbc.queryForList("""
                select id,spec from resources where api_version=? and kind='aliases' limit ?
                """, SCOPE.apiVersion(), work.probe())) {
            work.charge(1);
            specs.put((String) row.get("id"), JSON.readValue((byte[]) row.get("spec"), AliasesSpec.class));
        }
        // The repository has already staged SQL. Undo just the alias deltas in
        // memory so a caller cannot erase an applicable spelling mid-operation.
        for (var change : coordinator.current().changes().reversed()) {
            work.charge(1);
            change.after().filter(PolicyIndex::alias).ifPresent(image -> specs.remove(image.id()));
            change.before().filter(PolicyIndex::alias).ifPresent(image ->
                    specs.put(image.id(), JSON.treeToValue(image.body().path("spec"), AliasesSpec.class)));
        }
        var names = new HashMap<TypeKey,String>();
        for (var spec : specs.values()) {
            work.charge(spec.names.size());
            for (var alias : spec.names) {
                var key = new TypeKey(spec.apiVersion, lower(alias));
                var kind = lower(spec.kind);
                var previous = names.put(key, kind);
                require(previous == null || previous.equals(kind), "Ambiguous kind alias");
            }
        }
        return names;
    }

    private static boolean alias(Image image) {
        var type = image.address().type();
        return SCOPE.apiVersion().equals(type.apiVersion()) && type.kind().equalsIgnoreCase("Aliases");
    }

    static Address canonicalTarget(Address target, Map<TypeKey,String> aliases) {
        var type = new TypeKey(target.type().apiVersion(), lower(target.type().kind()));
        exact(type.apiVersion());
        exact(type.kind());
        String kind = aliases.getOrDefault(type, type.kind());
        return new Address(new TypeKey(type.apiVersion(), kind), lower(target.namespace()), lower(target.name()));
    }

    Set<UUID> match(Request request, Change change) {
        coordinator.current();
        var work = new WorkBudget(limits.getWork());
        var aliases = aliases(work);
        var target = request.target() == null ? null : canonicalTarget(request.target(), aliases);
        var matches = new HashSet<UUID>();
        for (var key : endpoints(change, aliases)) {
            for (var verb : verbs(change)) match(key, verb, change, matches, work);
            if (key.equals(target) || new Address(key.type(), key.namespace(), "").equals(target))
                match(key, request.verb(), change, matches, work);
        }
        return Set.copyOf(matches);
    }

    static Set<Address> endpoints(Change change, Map<TypeKey,String> aliases) {
        var keys = new HashSet<Address>();
        change.before().ifPresent(image -> keys.add(canonicalTarget(image.address(), aliases)));
        change.after().ifPresent(image -> keys.add(canonicalTarget(image.address(), aliases)));
        return keys;
    }

    static Set<String> verbs(Change change) {
        var verbs = new HashSet<String>();
        verbs.add(lower(change.verb()));
        if (change.before().isEmpty()) verbs.add("create");
        else if (change.after().isEmpty()) verbs.add("delete");
        else verbs.add("update");
        return verbs;
    }

    void match(Address key, String verb, Change change, Set<UUID> matches, WorkBudget work) {
        if (administrative(key.type())) return;
        work.charge(1);
        var rows = jdbc.queryForList("""
                select b.policy, r.compiled from scope_policy_bucket r join scope_policy_binding b on b.instance=r.binding
                where r.api_version in (?, '*') and r.kind in (?, '*') and r.verb in (?, '*')
                and r.namespace in (?, '*') and r.target_name in (?, '*') limit ?
                """, key.type().apiVersion(), key.type().kind(), lower(verb), key.namespace(), key.name(), work.probe());
        work.charge(rows.size());
        for (var row : rows) {
            var rule = JSON.readValue((String) row.get("compiled"), PolicyRule.class);
            rule.charge(work);
            if (rule.matches(change)) matches.add((UUID) row.get("policy"));
        }
    }

    Set<Address> resolve(Set<UUID> matches, WorkBudget work) throws UnavailablePolicy {
        var required = new HashSet<Address>();
        for (UUID id : matches) {
            work.charge(1);
            var data = jdbc.queryForList("select inputs from scope_policy where instance=?", String.class, id);
            if (data.isEmpty()) throw new UnavailablePolicy();
            var inputs = JSON.readValue(data.getFirst(), Input[].class);
            if (inputs.length == 0 || inputs.length > limits.getInput()) throw new UnavailablePolicy();
            work.charge(inputs.length);
            for (var input : inputs) {
                var scope = input.scope();
                if (jdbc.queryForList("""
                        select 1 from scope_instance i join scope_definition d on d.instance=i.instance
                        where i.instance=? and i.namespace=? and i.name=? and d.eligible
                        """, input.instance(), scope.namespace(), scope.name()).isEmpty()) throw new UnavailablePolicy();
                required.add(scope);
            }
        }
        return Set.copyOf(required);
    }
}
