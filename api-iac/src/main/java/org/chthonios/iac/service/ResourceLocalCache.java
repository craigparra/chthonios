package org.chthonios.iac.service;

import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * In-memory cache for frequently accessed IAC resource types.
 *
 * <p>Caches API groups, namespace hierarchy, custom resource definitions, resource schemas,
 * roles, role bindings, cryptographs, resource log policies, resource log policy bindings,
 * and resource index policies. Cache entries are loaded lazily from the
 * {@link ResourceRepository} on first access and invalidated explicitly via the
 * {@code clear*()} family of methods.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceLocalCache {

    private final ResourceRepository resourceRepository;

    private final HashMap<String, Object> apiVersions = new HashMap<>();
    private final HashMap<String, ApiGroup> apiGroups = new HashMap<>();
    private final HashMap<String, String> aliasesCache = new HashMap<>();
    // Names are matched case-insensitively, as the repository does.
    private final Map<String, Namespace> namespaceCache = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private final List<CustomResourceDefinition> customResourceDefinitions = new ArrayList<>();
    private final Map<String, CustomResourceDefinition> customResourceDefinitionsMap = new HashMap<>();
    private final List<ResourceSchema> resourceSchemas = new ArrayList<>();
    private final HashMap<String, ResourceSchema> resourceSchemasMap = new HashMap<>();

    private final HashMap<String, Role> rolesMap = new HashMap<>();
    private final HashMap<String, List<Role>> rolesKindXRefMap = new HashMap<>();

    private final HashMap<String, RoleBinding> roleBindingsMap = new HashMap<>();
    private boolean roleBindingsMapLoaded = false;
    private final HashMap<String, List<RoleBinding>> roleBindingsKindXRefMap = new HashMap<>();

    private final HashMap<String, Cryptograph> cryptographsMap = new HashMap<>();

    private final HashMap<String, ResourceLogPolicy> resourceLogPolicyMap = new HashMap<>();
    private final HashMap<String, List<ResourceLogPolicy>> resourceLogPolicyKindXRefMap = new HashMap<>();

    private final HashMap<String, ResourceLogPolicyBinding> resourceLogPolicyBindingsMap = new HashMap<>();
    private boolean resourceLogPolicyBindingsMapLoaded = false;
    private final HashMap<String, List<ResourceLogPolicyBinding>> resourceLogPolicyBindingsKindXRefMap = new HashMap<>();

    private final HashMap<String, ResourceIndexPolicy> resourceIndexPoliciesMap = new HashMap<>();
    private final HashMap<String, String> resourceIndexPolicyColumnsMap = new HashMap<>();

    private final HashMap<String, Notification> notificationsMap = new HashMap<>();

    /**
     * Creates a new {@code ResourceLocalCache} backed by the given repository.
     *
     * @param resourceRepository the repository used to load cache entries on demand
     */
    @Autowired
    public ResourceLocalCache(ResourceRepository resourceRepository) {
        this.resourceRepository = resourceRepository;
    }

    /**
     * Returns the mutable API versions cache map (kind → API version or error).
     *
     * @return the API versions cache map
     */
    public Map<String, Object> getApiVersions() {
        return apiVersions;
    }

    /**
     * Finds an {@link ApiGroup} by name, loading from the repository if not cached.
     *
     * @param name the API group name
     * @return the {@link ApiGroup}
     * @throws Exception if the API group cannot be found or loaded
     */
    public ApiGroup findApiGroup(String name) throws Exception{
        var apiGroup = apiGroups.get(name);
        if (apiGroup == null) {
            apiGroup = resourceRepository.findApiGroup(name);
            apiGroups.put(name, apiGroup);
        }
        return apiGroup;
    }

    public void addApiGroup(ApiGroup apiGroup) {
        apiGroups.put(apiGroup.getMetadata().getName(), apiGroup);
    }

    public void removeApiGroup(ApiGroup apiGroup) {
        apiGroups.remove(apiGroup.getMetadata().getName());
    }

    public Map<String, String> getAliases() throws Exception {
        if (ObjectUtils.isEmpty(aliasesCache)) {
            resourceRepository.queryKindredResources(Aliases.class).forEach(aliases -> {
                for (String alias : aliases.spec.names) {
                    aliasesCache.put(alias.toLowerCase(), aliases.spec.apiVersion + "/" + aliases.spec.kind);
                }
            });
        }

        return aliasesCache;
    }

    public Map<String, Namespace> getNamespaces() throws Exception {
        if (ObjectUtils.isEmpty(namespaceCache)) {
            resourceRepository.queryKindredResources(Namespace.class).forEach(namespace -> {
                namespaceCache.put(namespace.getMetadata().getName(), namespace);

            });
        }
        return namespaceCache;
    }

    /**
     * Returns the names of a namespace's ancestors, nearest first, by following the
     * {@code iac.chthonios.org/parent-resource} annotation to the root. Follows the cached namespaces on each call,
     * so a changed link applies to every descendant. Stops if the links form a cycle.
     *
     * @param namespace the namespace name
     * @return the ancestors' names, empty for a root or unknown namespace
     * @throws Exception if the namespaces cannot be loaded
     */
    public List<String> getNamespaceParents(String namespace) throws Exception {
        var parents = new ArrayList<String>();
        if (StringUtils.isEmpty(namespace)) return parents;
        var namespaces = getNamespaces();
        var current = namespaces.get(namespace);
        while (current != null) {
            var parent = Resource.Annotations.getParent(current);
            if (parent == null) break;
            var parentName = StringUtils.substringAfterLast(parent, "/");
            if (parentName.equalsIgnoreCase(namespace) || parents.stream().anyMatch(parentName::equalsIgnoreCase)) break;
            parents.add(parentName);
            current = namespaces.get(parentName);
        }
        return parents;
    }

    public void addNamespace(Namespace namespace) throws Exception {
        // Load the stored namespaces first: adding to an empty cache would make it look loaded.
        getNamespaces().put(namespace.getMetadata().getName(), namespace);
    }

    public void removeNamespace(Namespace namespace) {
        namespaceCache.remove(namespace.getMetadata().getName());
    }

    public List<CustomResourceDefinition> getCustomResourceDefinitions() throws Exception {
        return getCustomResourceDefinitions(true);
    }

    public CustomResourceDefinition getCustomResourceDefinition(Resource resource) throws Exception {
        return getCustomResourceDefinition(resource.getApiVersion(), resource.getKind());
    }

    public CustomResourceDefinition getCustomResourceDefinition(String apiVersion, String kind) throws Exception {
        getCustomResourceDefinitions(true);
        return this.customResourceDefinitionsMap.get(String.format("%s/%s", apiVersion, kind));
    }

    public List<CustomResourceDefinition> getCustomResourceDefinitions(boolean cache) throws Exception {
        List<CustomResourceDefinition> crds;
        if (cache && ObjectUtils.isNotEmpty(customResourceDefinitions)) {
            return customResourceDefinitions;
        } else {
            crds = resourceRepository.queryKindredResources(CustomResourceDefinition.class);
        }
        synchronized (customResourceDefinitions) {
            customResourceDefinitions.clear();
            customResourceDefinitionsMap.clear();
            for (var crd : crds) {
                customResourceDefinitions.add(crd);
                customResourceDefinitionsMap.put(String.format("%s/%s", crd.getSpec().getApiVersion(), crd.getSpec().getKind()), crd);
            }
        }
        return customResourceDefinitions;
    }

    public List<ResourceSchema> getResourceSchemas() throws Exception {
        List<ResourceSchema> schemas;
        if (ObjectUtils.isNotEmpty(resourceSchemas)) {
            return resourceSchemas;
        } else {
            schemas = resourceRepository.queryKindredResources(ResourceSchema.class);
        }
        synchronized (this.resourceSchemas) {
            for (var schema : schemas) {
                resourceSchemas.add(schema);
                this.resourceSchemasMap.put(schema.getMetadata().getName(), schema);
            }
            return resourceSchemas;
        }
    }

    public ResourceSchema getResourceSchema(String name) throws Exception {
        if (ObjectUtils.isNotEmpty(resourceSchemasMap)) {
            return resourceSchemasMap.get(name);
        }
        getResourceSchemas();
        return resourceSchemasMap.get(name);
    }

    private void loadCryptographs() throws Exception {
        List<Cryptograph> cryptographs;
        synchronized (cryptographsMap) {
            if (ObjectUtils.isEmpty(cryptographsMap)) {
                cryptographs = resourceRepository.queryKindredResources(Cryptograph.class);
                for (var cryptograph : cryptographs) {
                    addCryptograph(cryptograph);
                }
            }
        }
    }

    public void addCryptograph(Cryptograph cryptograph) {
        this.cryptographsMap.put(String.format("%s.%s", cryptograph.getMetadata().getName(), StringUtils.isNotEmpty(cryptograph.getMetadata().getNamespace()) ? cryptograph.getMetadata().getNamespace() : "default"), cryptograph);
    }

    public void removeCryptograph(Cryptograph cryptograph) {
        this.cryptographsMap.remove(String.format("%s.%s", cryptograph.getMetadata().getName(), StringUtils.isNotEmpty(cryptograph.getMetadata().getNamespace()) ? cryptograph.getMetadata().getNamespace() : "default"));
    }

    public Cryptograph getCryptograph(String name) throws Exception {
        return getCryptograph("default", name);
    }

    public Cryptograph getCryptograph(String namespace, String name) throws Exception {
        loadCryptographs();
        return cryptographsMap.get(String.format("%s.%s", name, namespace));
    }

    private void loadRoles() throws Exception {
        synchronized (rolesMap) {
            if (ObjectUtils.isEmpty(rolesMap)) {
                List<Role> roles = resourceRepository.queryKindredResources(Role.class);
                for (var role : roles) {
                    addRole(role);
                }
            }
        }
    }

    public void addRole(Role role) {
        this.rolesMap.put(String.format("%s.%s", role.getMetadata().getName(), StringUtils.isNotEmpty(role.getMetadata().getNamespace()) ? role.getMetadata().getNamespace() : "default"), role);
    }

    public void removeRole(Role role) {
        this.rolesMap.remove(String.format("%s.%s", role.getMetadata().getName(), StringUtils.isNotEmpty(role.getMetadata().getNamespace()) ? role.getMetadata().getNamespace() : "default"));
    }

    private List<RoleBinding> getRoleBindings() throws Exception {
        List<RoleBinding> roleBindings;
        if (roleBindingsMapLoaded) {
            return roleBindingsMap.values().stream().toList();
        } else {
            roleBindings = resourceRepository.queryKindredResources(RoleBinding.class);
            roleBindingsMapLoaded = true;
        }
        for (var rb : roleBindings) {
            addRoleBinding(rb);
        }
        return roleBindingsMap.values().stream().toList();
    }

    public void addRoleBinding(RoleBinding roleBinding) throws Exception {
        this.roleBindingsMap.put(String.format("%s.%s", roleBinding.getMetadata().getName(), StringUtils.isNotEmpty(roleBinding.getMetadata().getNamespace()) ? roleBinding.getMetadata().getNamespace() : "default"), roleBinding);
        var roleRef = roleBinding.getSpec().getRoleRef();
        if (org.apache.commons.lang3.StringUtils.isEmpty(roleBinding.getMetadata().getNamespace())) {
            var role = getRole(roleRef.getName());
            addRoleToRoleBindingsKindXRefMap(role, roleBinding);
        } else {
            var role = getRole(roleBinding.getMetadata().getNamespace(), roleRef.getName());
            addRoleToRoleBindingsKindXRefMap(role, roleBinding);
        }
    }

    public void removeRoleBinding(RoleBinding roleBinding) {
        this.roleBindingsMap.remove(String.format("%s.%s", roleBinding.getMetadata().getName(), StringUtils.isNotEmpty(roleBinding.getMetadata().getNamespace()) ? roleBinding.getMetadata().getNamespace() : "default"));
    }

    public Role getRole(String name) throws Exception {
        return getRole("default", name);
    }

    public Role getRole(String namespace, String name) throws Exception {
        loadRoles();
        return rolesMap.get(String.format("%s.%s", name, namespace));
    }

    public Map<String, List<RoleBinding>> getRoleBindingsKindXRefMap() throws Exception {
        if (ObjectUtils.isEmpty(roleBindingsKindXRefMap)) {
            synchronized (roleBindingsMap) {
                for (var roleBinding : getRoleBindings()) {
                    var roleRef = roleBinding.getSpec().getRoleRef();
                    Role role;
                    if (ObjectUtils.isNotEmpty(roleBinding.getMetadata().getNamespace())) {
                        role = getRole(roleBinding.getMetadata().getNamespace(), roleRef.getName());
                    } else {
                        role = getRole(roleRef.getName());
                    }
                    addRoleToRoleBindingsKindXRefMap(role, roleBinding);
                }
            }
        }
        return roleBindingsKindXRefMap;
    }

    public List<RoleBinding> getRoleBindingsKindXRef(String apiGroup, String kind) throws Exception {
        List<RoleBinding> roleBindings = new ArrayList<>();
        roleBindings.addAll(getRoleBindingsKindXRef("*/*"));
        roleBindings.addAll(getRoleBindingsKindXRef(String.format("%s/%s", apiGroup, "*")));
        roleBindings.addAll(getRoleBindingsKindXRef(String.format("%s/%s", "*", kind)));
        roleBindings.addAll(getRoleBindingsKindXRef(String.format("%s/%s", apiGroup, kind)));
        return roleBindings;
    }

    public List<RoleBinding> getRoleBindingsKindXRef(String ref) throws Exception {
        var bindings = getRoleBindingsKindXRefMap().get(ref);
        if (ObjectUtils.isNotEmpty(bindings)) {
            return bindings;
        }
        return new ArrayList<>();
    }

    public void addRoleToRoleBindingsKindXRefMap(Role role, RoleBinding roleBinding) {
        for (var rule : role.getSpec().getRules()) {
            for (var resource : rule.getResources()) {
                for (var apiGroup : rule.getApiGroups()) {
                    var ref = String.format("%s/%s", apiGroup, resource);
                    rolesKindXRefMap.computeIfAbsent(ref, k -> new ArrayList<>());
                    roleBindingsKindXRefMap.computeIfAbsent(ref, k -> new ArrayList<>());
                    final Role rl = role;
                    final RoleBinding rb = roleBinding;
                    if (rolesKindXRefMap.get(ref).stream().noneMatch(r -> Objects.equals(rl.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rl.getMetadata().getName(), r.getMetadata().getName()))) {
                        rolesKindXRefMap.get(ref).add(role);
                    }
                    if (roleBindingsKindXRefMap.get(ref).stream().noneMatch(r -> Objects.equals(rb.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rb.getMetadata().getName(), r.getMetadata().getName()))) {
                        roleBindingsKindXRefMap.get(ref).add(roleBinding);
                    }
                }
            }
        }
    }

    /**
     * Returns all role bindings applicable to the given API version and kind.
     *
     * @param apiVersion the API version of the resource
     * @param kind       the resource kind
     * @return the list of matching {@link RoleBinding} objects
     * @throws Exception if cache loading fails
     */
    public List<RoleBinding> getRoleBindingsForKind(String apiVersion, String kind) throws Exception {
        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));
        return getRoleBindingsKindXRef(apiGroup, kind);
    }

    public RoleBinding getRoleBinding(String name) throws Exception {
        return getRoleBinding("default", name);
    }

    public RoleBinding getRoleBinding(String namespace, String name) throws Exception {
        getRoleBindings();
        return roleBindingsMap.get(String.format("%s.%s", name, namespace));
    }

    private void loadResourceLogPolicies() throws Exception {
        synchronized (resourceLogPolicyMap) {
            if (ObjectUtils.isEmpty(resourceLogPolicyMap)) {
                List<ResourceLogPolicy> rlps = resourceRepository.queryKindredResources(ResourceLogPolicy.class);
                for (var rlp : rlps) {
                    addResourceLogPolicy(rlp);
                }
            }
        }
    }

    public void addResourceLogPolicy(ResourceLogPolicy resourceLogPolicy) {
        this.resourceLogPolicyMap.put(String.format("%s.%s", resourceLogPolicy.getMetadata().getName(), StringUtils.isNotEmpty(resourceLogPolicy.getMetadata().getNamespace()) ? resourceLogPolicy.getMetadata().getNamespace() : "default"), resourceLogPolicy);
    }

    public void removeResourceLogPolicy(ResourceLogPolicy resourceLogPolicy) {
        this.resourceLogPolicyMap.remove(String.format("%s.%s", resourceLogPolicy.getMetadata().getName(), StringUtils.isNotEmpty(resourceLogPolicy.getMetadata().getNamespace()) ? resourceLogPolicy.getMetadata().getNamespace() : "default"));
    }

    public ResourceLogPolicy getResourceLogPolicy(String name) throws Exception {
        return getResourceLogPolicy("default", name);
    }

    public ResourceLogPolicy getResourceLogPolicy(String namespace, String name) throws Exception {
        loadResourceLogPolicies();
        return resourceLogPolicyMap.get(String.format("%s.%s", name, namespace));
    }

    public Map<String, List<ResourceLogPolicyBinding>> getResourceLogPolicyBindingsKindXRefMap() throws Exception {
        if (ObjectUtils.isEmpty(resourceLogPolicyBindingsKindXRefMap)) {
            synchronized (resourceLogPolicyBindingsMap) {
                for (var resourceLogPolicyBinding : getResourceLogPolicyBindings()) {
                    var policyRef = resourceLogPolicyBinding.getSpec().getPolicyRef();
                    ResourceLogPolicy policy;
                    if (ObjectUtils.isNotEmpty(resourceLogPolicyBinding.getMetadata().getNamespace())) {
                        policy = getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getNamespace(), policyRef.getName());
                    } else {
                        policy = getResourceLogPolicy(policyRef.getName());
                    }
                    addPolicyToResourcePolicyBindingsKindXRefMap(policy, resourceLogPolicyBinding);
                }
            }
        }
        return resourceLogPolicyBindingsKindXRefMap;
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindingsKindXRef(String apiGroup, String kind) throws Exception {
        List<ResourceLogPolicyBinding> resourceLogPolicyBindings = new ArrayList<>();
        resourceLogPolicyBindings.addAll(getResourceLogPolicyBindingsKindXRef("*/*"));
        resourceLogPolicyBindings.addAll(getResourceLogPolicyBindingsKindXRef(String.format("%s/%s", apiGroup, "*")));
        resourceLogPolicyBindings.addAll(getResourceLogPolicyBindingsKindXRef(String.format("%s/%s", "*", kind)));
        resourceLogPolicyBindings.addAll(getResourceLogPolicyBindingsKindXRef(String.format("%s/%s", apiGroup, kind)));
        return resourceLogPolicyBindings;
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindingsKindXRef(String ref) throws Exception {
        var bindings = getResourceLogPolicyBindingsKindXRefMap().get(ref);
        if (ObjectUtils.isNotEmpty(bindings)) {
            return bindings;
        }
        return new ArrayList<>();
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindings() throws Exception {
        List<ResourceLogPolicyBinding> resourceLogPolicyBindings;
        if (resourceLogPolicyBindingsMapLoaded) {
            return resourceLogPolicyBindingsMap.values().stream().toList();
        } else {
            resourceLogPolicyBindings = resourceRepository.queryKindredResources(ResourceLogPolicyBinding.class);
            resourceLogPolicyBindingsMapLoaded = true;
        }
        for (var rb : resourceLogPolicyBindings) {
            addResourceLogPolicyBinding(rb);
        }
        return resourceLogPolicyBindingsMap.values().stream().toList();
    }

    public void addResourceLogPolicyBinding(ResourceLogPolicyBinding resourceLogPolicyBinding) throws Exception {
        this.resourceLogPolicyBindingsMap.put(String.format("%s.%s", resourceLogPolicyBinding.getMetadata().getName(), StringUtils.isNotEmpty(resourceLogPolicyBinding.getMetadata().getNamespace()) ? resourceLogPolicyBinding.getMetadata().getNamespace() : "default"), resourceLogPolicyBinding);
        if (org.apache.commons.lang3.StringUtils.isEmpty(resourceLogPolicyBinding.getMetadata().getNamespace())) {
            var rlp = getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getName());
            addPolicyToResourcePolicyBindingsKindXRefMap(rlp, resourceLogPolicyBinding);
        } else {
            var rlp = getResourceLogPolicy(resourceLogPolicyBinding.getMetadata().getNamespace(), resourceLogPolicyBinding.getMetadata().getName());
            addPolicyToResourcePolicyBindingsKindXRefMap(rlp, resourceLogPolicyBinding);
        }
    }

    public void removeResourceLogPolicyBinding(ResourceLogPolicyBinding roleBinding) {
        this.resourceLogPolicyBindingsMap.remove(String.format("%s.%s", roleBinding.getMetadata().getName(), StringUtils.isNotEmpty(roleBinding.getMetadata().getNamespace()) ? roleBinding.getMetadata().getNamespace() : "default"));
    }

    public void addPolicyToResourcePolicyBindingsKindXRefMap(ResourceLogPolicy rlp, ResourceLogPolicyBinding rlpBinding) {
        for (var rule : rlpBinding.getSpec().getRules()) {
            for (var resource : rule.getResources()) {
                for (var apiGroup : rule.getApiGroups()) {
                    var ref = String.format("%s/%s", apiGroup, resource);
                    resourceLogPolicyKindXRefMap.computeIfAbsent(ref, k -> new ArrayList<>());
                    resourceLogPolicyBindingsKindXRefMap.computeIfAbsent(ref, k -> new ArrayList<>());
                    final ResourceLogPolicy rl = rlp;
                    final ResourceLogPolicyBinding rb = rlpBinding;
                    if (resourceLogPolicyKindXRefMap.get(ref).stream().noneMatch(r -> rl != null && r != null &&  Objects.equals(rl.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rl.getMetadata().getName(), r.getMetadata().getName()))) {
                        resourceLogPolicyKindXRefMap.get(ref).add(rlp);
                    }
                    if (resourceLogPolicyBindingsKindXRefMap.get(ref).stream().noneMatch(r -> rb != null && r != null && Objects.equals(rb.getMetadata().getNamespace(), r.getMetadata().getNamespace()) && Objects.equals(rb.getMetadata().getName(), r.getMetadata().getName()))) {
                        resourceLogPolicyBindingsKindXRefMap.get(ref).add(rlpBinding);
                    }
                }
            }
        }
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindingsForKind(String apiVersion, String kind) throws Exception {
        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));
        return getResourceLogPolicyBindingsKindXRef(apiGroup, kind);
    }

    /** The API version an index policy applies to when its spec doesn't say. */
    public static final String DEFAULT_INDEX_POLICY_API_VERSION = "iac.chthonios.org/v1";

    /**
     * The API version of the kind a policy indexes: {@code spec.apiVersion}, or {@code iac.chthonios.org/v1}.
     *
     * @param policy the index policy
     * @return the API version the policy applies to
     */
    public static String indexedApiVersion(ResourceIndexPolicy policy) {
        var apiVersion = policy.getSpec() != null ? policy.getSpec().getApiVersion() : null;
        return StringUtils.isNotEmpty(apiVersion) ? apiVersion : DEFAULT_INDEX_POLICY_API_VERSION;
    }

    /**
     * The kind a policy indexes: its name, without the qualified prefix when the name is the long form
     * ({@code rdf-chthonios-org-v1-Statement} with {@code spec.apiVersion: rdf.chthonios.org/v1} indexes {@code Statement}).
     *
     * @param policy the index policy
     * @return the kind the policy applies to
     */
    public static String indexedKind(ResourceIndexPolicy policy) {
        var name = policy.getMetadata().getName();
        var prefix = qualifiedResourceIndexPolicyName(indexedApiVersion(policy), "");
        return name.startsWith(prefix) && name.length() > prefix.length() ? name.substring(prefix.length()) : name;
    }

    /**
     * The keys a policy is registered under: its qualified key ({@code <apiVersion-with-dashes>-<kind>}) and
     * its metadata name. Lookups by apiVersion and kind use the qualified key; the name keeps
     * {@link #getResourceIndexPolicy(String)} and kind-only column lookups working.
     */
    private static List<String> resourceIndexPolicyKeys(ResourceIndexPolicy policy) {
        var qualified = qualifiedResourceIndexPolicyName(indexedApiVersion(policy), indexedKind(policy));
        var name = policy.getMetadata().getName();
        return qualified.equals(name) ? List.of(qualified) : List.of(qualified, name);
    }

    public void addResourceIndexPolicy(ResourceIndexPolicy resourceIndexPolicy) {
        for (var key : resourceIndexPolicyKeys(resourceIndexPolicy)) {
            this.resourceIndexPoliciesMap.put(String.format("%s.default", key), resourceIndexPolicy);
            for (ResourceIndexPolicySpecItem item : resourceIndexPolicy.getSpec().getItems()) {
                resourceIndexPolicyColumnsMap.put(String.format("%s.%s", key, item.getName()), item.getColumn());
            }
        }
    }

    public void removeResourceIndexPolicy(ResourceIndexPolicy resourceIndexPolicy) {
        for (var key : resourceIndexPolicyKeys(resourceIndexPolicy)) {
            for (ResourceIndexPolicySpecItem item : resourceIndexPolicy.getSpec().getItems()) {
                resourceIndexPolicyColumnsMap.remove(String.format("%s.%s", key, item.getName()), item.getColumn());
            }
            this.resourceIndexPoliciesMap.remove(String.format("%s.default", key), resourceIndexPolicy);
        }
    }

    public void removeResourceIndexPolicy(String name) {
        var rip = this.resourceIndexPoliciesMap.get(String.format("%s.default", name));
        if (rip != null) removeResourceIndexPolicy(rip);
    }

    /**
     * Returns the index policy registered under a key: a metadata name or a qualified key.
     */
    public ResourceIndexPolicy getResourceIndexPolicy(String name) throws Exception {
        loadResourceIndexPolicies();
        return resourceIndexPoliciesMap.get(String.format("%s.default", name));
    }

    /**
     * Returns the index policy for a kind in an API version, see {@link #getResourceIndexPolicyName(String, String)}.
     *
     * @param apiVersion the resource's API version, may be empty
     * @param kind       the resource's kind
     * @return the matching policy, or {@code null} if none
     */
    public ResourceIndexPolicy getResourceIndexPolicy(String apiVersion, String kind) throws Exception {
        var name = getResourceIndexPolicyName(apiVersion, kind);
        return name != null ? getResourceIndexPolicy(name) : null;
    }

    /**
     * Returns the key of the index policy for a kind in an API version, used for indexing and for index column
     * lookups ({@link #getResourceIndexPolicyColumn(String, String)}):
     * <ul>
     *   <li>the policy whose {@code spec.apiVersion} (default {@code iac.chthonios.org/v1}) and kind match, by its
     *       qualified key, for example {@code rdf-chthonios-org-v1-Statement};</li>
     *   <li>otherwise a policy named after the bare kind with no {@code spec.apiVersion}, which applies to the kind in
     *       any API version (the behaviour before policies had an apiVersion);</li>
     *   <li>without an apiVersion, the bare kind, as kind-only callers always used.</li>
     * </ul>
     *
     * @param apiVersion the resource's API version, may be empty
     * @param kind       the resource's kind
     * @return the policy key, the bare kind when no apiVersion was given, or {@code null} if no policy applies
     */
    public String getResourceIndexPolicyName(String apiVersion, String kind) throws Exception {
        loadResourceIndexPolicies();
        if (StringUtils.isEmpty(apiVersion) || StringUtils.isEmpty(kind)) return kind;
        var qualified = qualifiedResourceIndexPolicyName(apiVersion, kind);
        if (resourceIndexPoliciesMap.containsKey(String.format("%s.default", qualified))) return qualified;
        var bare = resourceIndexPoliciesMap.get(String.format("%s.default", kind));
        if (bare != null && (bare.getSpec() == null || StringUtils.isEmpty(bare.getSpec().getApiVersion()))) return kind;
        return null;
    }

    /**
     * The qualified index policy key for a kind, matching the qualified CustomResourceDefinition and
     * Aliases names: {@code rdf.chthonios.org/v1} + {@code Statement} -> {@code rdf-chthonios-org-v1-Statement}.
     *
     * @param apiVersion the API version
     * @param kind       the kind
     * @return the qualified policy key
     */
    public static String qualifiedResourceIndexPolicyName(String apiVersion, String kind) {
        return String.format("%s-%s", apiVersion.replace(".", "-").replace("/", "-"), kind);
    }

    /**
     * Returns the column for a named index item of a policy. {@code kind} is a policy key (from
     * {@link #getResourceIndexPolicyName(String, String)}) or a bare kind; a bare kind with no policy of that name
     * falls back to the kind's {@code iac.chthonios.org/v1} policy.
     */
    public String getResourceIndexPolicyColumn(String kind, String name) throws Exception {
        loadResourceIndexPolicies();
        var column = resourceIndexPolicyColumnsMap.get(String.format("%s.%s", StringUtils.isNotEmpty(kind) ? kind : "null", name));
        if (column == null && StringUtils.isNotEmpty(kind))
            column = resourceIndexPolicyColumnsMap.get(String.format("%s.%s", qualifiedResourceIndexPolicyName(DEFAULT_INDEX_POLICY_API_VERSION, kind), name));
        return column;
    }

    private void loadResourceIndexPolicies() throws Exception {
        synchronized (resourceIndexPoliciesMap) {
            if (ObjectUtils.isEmpty(resourceIndexPoliciesMap)) {
                List<ResourceIndexPolicy> policies = resourceRepository.queryKindredResources(ResourceIndexPolicy.class);
                for (var policy : policies) {
                    addResourceIndexPolicy(policy);
                }
            }
        }
    }

    /**
     * Evicts all entries from all cache maps, forcing a full reload on next access.
     */
    public void clear() {
        clearCustomResourceDefinitionCaches();
        clearResourceSchemaCaches();
        clearRoleCaches();
        clearRoleBindingCaches();
        clearCryptographCache();
        clearResourceLogPolicyCaches();
    }

    public void clearAliasesCache() {
        synchronized (aliasesCache) {
            aliasesCache.clear();
        }
    }

    public void clearCustomResourceDefinitionCaches() {
        this.apiVersions.clear();
        this.clearAliasesCache();
        synchronized (customResourceDefinitions) {
            this.customResourceDefinitions.clear();
            this.customResourceDefinitionsMap.clear();
        }
    }

    public void clearResourceSchemaCaches() {
        this.resourceSchemasMap.clear();
        synchronized (this.resourceSchemas) {
            this.resourceSchemas.clear();
        }
    }

    public void clearRoleCaches() {
        this.rolesMap.clear();
        clearRoleBindingXrefCaches();
    }

    public void clearRoleBindingCaches() {
        this.roleBindingsKindXRefMap.clear();
        this.rolesKindXRefMap.clear();
        synchronized (roleBindingsMap) {
            this.roleBindingsMap.clear();
            roleBindingsMapLoaded = false;
        }
    }

    public void clearRoleBindingXrefCaches() {
        this.roleBindingsKindXRefMap.clear();
        this.rolesKindXRefMap.clear();
    }

    public void clearResourceLogPolicyBindingXrefCaches() {
        this.resourceLogPolicyKindXRefMap.clear();
    }

    public void clearCryptographCache() {
        this.cryptographsMap.clear();
    }

    public void clearResourceLogPolicyCaches() {
        this.resourceLogPolicyMap.clear();
        this.resourceLogPolicyBindingsKindXRefMap.clear();
        this.resourceLogPolicyKindXRefMap.clear();
        synchronized (resourceLogPolicyBindingsMap) {
            this.resourceLogPolicyBindingsMap.clear();
        }
    }

    public void clearNotificationCache() {
        notificationsMap.clear();
    }

    private void loadNotifications() throws Exception {
        List<Notification> notifications;
        synchronized (notificationsMap) {
            if (ObjectUtils.isEmpty(notificationsMap)) {
                notifications = resourceRepository.queryKindredResources(Notification.class);
                for (var notification : notifications) {
                    addNotification(notification);
                }
            }
        }
    }

    public void addNotification(Notification notification) {
        this.notificationsMap.put(String.format("%s.%s", notification.getMetadata().getName(), StringUtils.isNotEmpty(notification.getMetadata().getNamespace()) ? notification.getMetadata().getNamespace() : "default"), notification);
    }

    public void removeNotification(String namespace, String name) {
        this.notificationsMap.remove(String.format("%s.%s", name, StringUtils.isNotEmpty(namespace) ? namespace : "default"));
    }

    public Notification getNotification(String name) throws Exception {
        return getNotification("default", name);
    }

    public Notification getNotification(String namespace, String name) throws Exception {
        loadNotifications();
        return notificationsMap.get(String.format("%s.%s", name, namespace));
    }

    public List<Notification> getNotifications() throws Exception {
        loadNotifications();
        return notificationsMap.values().stream().toList();
    }
}
