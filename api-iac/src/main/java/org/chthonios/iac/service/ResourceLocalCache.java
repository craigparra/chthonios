package org.chthonios.iac.service;

import com.networknt.schema.JsonSchema;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.publication.PublicationDirectory;
import org.chthonios.iac.service.scope.TypeRevision;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBinding;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * In-memory cache for frequently accessed IAC resource types.
 *
 * <p>Caches API groups, namespace hierarchy, custom resource definitions, resource schemas,
 * roles, role bindings, cryptographs, resource log policies, resource log policy bindings,
 * and resource index policies. Each kind is loaded whole from the {@link ResourceRepository} on first
 * access, and loaded again after {@link #onChange(Resource, String)}. {@link ResourceService} calls that for
 * its own changes before it replies, and the operators call it for changes made by any instance.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceLocalCache {

    private static final Logger logger = LoggerFactory.getLogger(ResourceLocalCache.class);

    private final ResourceRepository resourceRepository;
    private final PublicationDirectory publications;
    private final int authorityLimit;

    /** The definitions, with the API versions (or errors) that {@link ResourceRegistry} has resolved from them. */
    private record CustomResourceDefinitions(List<CustomResourceDefinition> items, Map<String, Object> apiVersions) {}

    /** All bindings, and the same by each {@code apiGroup/kind} (either may be {@code *}) they cover. */
    private record ResourceLogPolicyBindings(List<ResourceLogPolicyBinding> items, Map<String, List<ResourceLogPolicyBinding>> byKind) {}

    /** Policies and their columns, by each of {@link #resourceIndexPolicyKeys(ResourceIndexPolicy)}. */
    private record ResourceIndexPolicies(Map<String, ResourceIndexPolicy> byKey, Map<String, String> columns) {}

    // Nothing stored yet isn't kept, except where every request would otherwise query again.
    /** One load of the schemas, with what has been compiled from it. Compiling follows every reference, so it's slow. */
    private static final class ResourceSchemas {
        private final List<ResourceSchema> items;
        private final Map<String, JsonSchema> compiled = new HashMap<>();
        private Function<String, JsonSchema> compiler;

        private ResourceSchemas(List<ResourceSchema> items) {
            this.items = items;
        }

        private synchronized JsonSchema compile(String schema, Function<List<ResourceSchema>, Function<String, JsonSchema>> compilers) {
            if (compiler == null) compiler = compilers.apply(items);
            return compiled.computeIfAbsent(schema, compiler);
        }
    }

    private final Snapshot<Map<String, ApiGroup>> apiGroups = new Snapshot<>(ConcurrentHashMap::new, groups -> true);
    private final Snapshot<Map<String, String>> aliases = new Snapshot<>(this::loadAliases, ObjectUtils::isNotEmpty, TypeRevision.ALIASES, this::revision);
    private final Snapshot<Map<String, Namespace>> namespaces = new Snapshot<>(this::loadNamespaces, ObjectUtils::isNotEmpty);
    private final Snapshot<CustomResourceDefinitions> customResourceDefinitions = new Snapshot<>(this::loadCustomResourceDefinitions, crds -> true, TypeRevision.KINDS, this::revision);
    private final Snapshot<ResourceSchemas> resourceSchemas = new Snapshot<>(() -> new ResourceSchemas(query(ResourceSchema.class)), schemas -> !schemas.items.isEmpty(), TypeRevision.SCHEMAS, this::revision);
    private final Snapshot<Map<String, Cryptograph>> cryptographs = new Snapshot<>(() -> byName(Cryptograph.class), ObjectUtils::isNotEmpty);
    private final Snapshot<Map<String, Role>> roles = new Snapshot<>(() -> byName(Role.class), ObjectUtils::isNotEmpty);
    private final Snapshot<Map<String, List<RoleBinding>>> roleBindings = new Snapshot<>(this::loadRoleBindings, bindings -> true);
    private final Snapshot<Map<String, ResourceLogPolicy>> resourceLogPolicies = new Snapshot<>(() -> byName(ResourceLogPolicy.class), ObjectUtils::isNotEmpty);
    private final Snapshot<ResourceLogPolicyBindings> resourceLogPolicyBindings = new Snapshot<>(this::loadResourceLogPolicyBindings, bindings -> true);
    private final Snapshot<ResourceIndexPolicies> resourceIndexPolicies = new Snapshot<>(this::loadResourceIndexPolicies, policies -> !policies.byKey().isEmpty());

    private final HashMap<String, Notification> notificationsMap = new HashMap<>();

    /**
     * Creates a new {@code ResourceLocalCache} backed by the given repository.
     *
     * @param resourceRepository the repository used to load cache entries on demand
     */
    public ResourceLocalCache(ResourceRepository resourceRepository) {
        this(resourceRepository, null);
    }

    /** Creates the shared cache, which loads each type of resource without an authority limit. */
    @Autowired
    public ResourceLocalCache(ResourceRepository resourceRepository, PublicationDirectory publications) {
        this(resourceRepository, publications, 0);
    }

    private ResourceLocalCache(ResourceRepository resourceRepository, PublicationDirectory publications, int authorityLimit) {
        this.resourceRepository = resourceRepository;
        this.publications = publications;
        this.authorityLimit = authorityLimit;
    }

    /** Isolated read view for one fenced authorisation check. No publication or shared snapshots. */
    ResourceLocalCache authorityView(int limit) {
        if (limit < 1) throw new IllegalArgumentException("Expected positive authority budget");
        return new ResourceLocalCache(resourceRepository, null, limit);
    }

    /** Loads the resources that decide access and keeps them fixed for this view. */
    void freezeAuthority() throws Exception {
        if (authorityLimit == 0) throw new IllegalStateException("Expected isolated authority view");
        aliases.freeze();
        namespaces.freeze();
        cryptographs.freeze();
        roles.freeze();
        roleBindings.freeze();
    }

    /**
     * Drops what a stored change makes out of date, so the next read loads it again. Call it once the change is
     * committed. Repeating it, or calling it out of order, only costs a load.
     *
     * @param resource the changed resource
     * @param verb     what happened to it; only {@code create}, {@code update}, {@code patch} and {@code delete} count
     */
    public void onChange(Resource resource, String verb) {
        if (!isChange(verb)) return;
        TypeRevision.of(resource.getApiVersion(), resource.getKind()).ifPresent(list -> snapshot(list).release());
        switch (String.format("%s/%s", resource.getApiVersion(), resource.getKind()).toLowerCase(Locale.ROOT)) {
            case "iac.chthonios.org/v1/cloudeventdestination",
                 "iac.chthonios.org/v1/resourcepublicationpolicy",
                 "iac.chthonios.org/v1/resourcepublicationpolicybinding" -> {
                if (publications != null) publications.configurationChanged();
            }
            case "iac.chthonios.org/v1/aliases" -> {
                aliases.clear();
                roleBindings.clear();
            }
            case "iac.chthonios.org/v1/apigroup" -> apiGroups.clear();
            case "iac.chthonios.org/v1/cryptograph" -> cryptographs.clear();
            case "iac.chthonios.org/v1/customresourcedefinition" -> {
                resourceSchemas.clear();
                aliases.clear();
                roleBindings.clear();
                customResourceDefinitions.clear();
            }
            case "iac.chthonios.org/v1/namespace" -> {
                if ("delete".equals(verb) || !hasCachedParent(resource)) namespaces.clear();
            }
            case "iac.chthonios.org/v1/resourceindexpolicy" -> resourceIndexPolicies.clear();
            case "iac.chthonios.org/v1/resourcelogpolicy" -> resourceLogPolicies.clear();
            case "iac.chthonios.org/v1/resourcelogpolicybinding" -> resourceLogPolicyBindings.clear();
            case "iac.chthonios.org/v1/resourceschema" -> resourceSchemas.clear();
            case "rbac.chthonios.org/v1/role" -> {
                // Bindings are held by the kinds their role covers. Cleared second, as loading them reads the roles.
                roles.clear();
                roleBindings.clear();
            }
            case "rbac.chthonios.org/v1/rolebinding" -> roleBindings.clear();
            default -> { }
        }
    }

    /**
     * Drops what the scope operation on this thread holds for a list that it has just changed. Other callers see the
     * change through {@link #onChange} once it's committed.
     */
    public void onUncommittedChange(TypeRevision list) {
        snapshot(list).forget();
    }

    private Snapshot<?> snapshot(TypeRevision list) {
        return switch (list) {
            case SCHEMAS -> resourceSchemas;
            case KINDS -> customResourceDefinitions;
            case ALIASES -> aliases;
        };
    }

    /** An authority view reads a limited number of rows, so it has no revision to share a list by. */
    private Long revision(TypeRevision list) {
        return authorityLimit == 0 ? resourceRepository.typeRevision(list) : null;
    }

    /**
     * Whether a verb changes the stored resource.
     *
     * @param verb the verb
     * @return {@code true} for create, update, patch and delete
     */
    public static boolean isChange(String verb) {
        return switch (verb) {
            case "create", "update", "patch", "delete" -> true;
            default -> false;
        };
    }

    /**
     * Whether the loaded namespaces already give this one its parent. Only ancestry is read from them, so most new
     * namespaces (which have no parent) needn't cause a load.
     */
    private boolean hasCachedParent(Resource namespace) {
        var loaded = namespaces.loaded();
        if (loaded == null) return false;
        var cached = loaded.get(namespace.getMetadata().getName());
        return Objects.equals(cached == null ? null : Resource.Annotations.getParent(cached), Resource.Annotations.getParent(namespace));
    }

    private <T extends Resource> List<T> query(Class<T> type) throws Exception {
        if (authorityLimit == 0) return List.copyOf(resourceRepository.queryKindredResources(type));
        return resourceRepository.queryAuthorityResources(type, authorityLimit);
    }

    private <T extends Resource> Map<String, T> byName(Class<T> type) throws Exception {
        var map = new HashMap<String, T>();
        for (var resource : query(type)) {
            map.put(key(resource.getMetadata().getNamespace(), resource.getMetadata().getName()), resource);
        }
        return Collections.unmodifiableMap(map);
    }

    private static String key(String namespace, String name) {
        return String.format("%s.%s", name, StringUtils.isNotEmpty(namespace) ? namespace : "default");
    }

    /**
     * Returns the mutable API versions cache map (kind → API version or error). It belongs to the custom resource
     * definitions loaded at the time: read it before them, so that a result from newer ones can't outlive them.
     *
     * @return the API versions cache map
     * @throws Exception if the custom resource definitions cannot be loaded
     */
    public Map<String, Object> getApiVersions() throws Exception {
        return customResourceDefinitions.get().apiVersions();
    }

    /**
     * Finds an {@link ApiGroup} by name, loading from the repository if not cached.
     *
     * @param name the API group name
     * @return the {@link ApiGroup}
     * @throws Exception if the API group cannot be found or loaded
     */
    public ApiGroup findApiGroup(String name) throws Exception{
        // Taken before the query: a change replaces the map, so an overtaken result goes into the discarded one.
        var groups = apiGroups.get();
        var apiGroup = groups.get(name);
        if (apiGroup == null) {
            apiGroup = resourceRepository.findApiGroup(name);
            groups.put(name, apiGroup);
        }
        return apiGroup;
    }

    /** Returns the qualified kind for each lower-case alias. */
    public Map<String, String> getAliases() throws Exception {
        return aliases.get();
    }

    /** Returns the canonical kind for an alias, or the given name when there is none. */
    String getCanonicalKind(String kind) throws Exception {
        if (kind == null || "*".equals(kind)) return kind;
        String qualified = getAliases().get(kind.toLowerCase(Locale.ROOT));
        return qualified == null ? kind : qualified.substring(qualified.lastIndexOf('/') + 1);
    }

    private Map<String, String> loadAliases() throws Exception {
        var map = new HashMap<String, String>();
        for (var resource : query(Aliases.class)) {
            for (String alias : resource.spec.names) {
                map.put(alias.toLowerCase(Locale.ROOT), resource.spec.apiVersion + "/" + resource.spec.kind);
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private Map<String, Namespace> loadNamespaces() throws Exception {
        // Names are matched case-insensitively, as the repository does.
        var map = new TreeMap<String, Namespace>(String.CASE_INSENSITIVE_ORDER);
        for (var namespace : query(Namespace.class)) {
            map.put(namespace.getMetadata().getName(), namespace);
        }
        return Collections.unmodifiableMap(map);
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
        var namespaces = this.namespaces.get();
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

    private CustomResourceDefinitions loadCustomResourceDefinitions() throws Exception {
        return new CustomResourceDefinitions(query(CustomResourceDefinition.class), Collections.synchronizedMap(new HashMap<>()));
    }

    /** Returns the custom resource definitions. */
    public List<CustomResourceDefinition> getCustomResourceDefinitions() throws Exception {
        return customResourceDefinitions.get().items();
    }

    /**
     * Loads the custom resource definitions again, for when one that's missing may have been created by another
     * instance whose event hasn't arrived.
     */
    public void refreshCustomResourceDefinitions() {
        customResourceDefinitions.clear();
        customResourceDefinitions.release();
    }

    public CustomResourceDefinition getCustomResourceDefinition(Resource resource) throws Exception {
        return getCustomResourceDefinition(resource.getApiVersion(), resource.getKind());
    }

    /**
     * Returns the definition of a custom kind, ignoring case. Checks the repository before reporting it missing.
     *
     * @param apiVersion the API version
     * @param kind       the kind
     * @return the definition, or {@code null} if there is none
     * @throws Exception if the definitions cannot be loaded
     */
    public CustomResourceDefinition getCustomResourceDefinition(String apiVersion, String kind) throws Exception {
        var found = findCustomResourceDefinition(apiVersion, kind);
        if (found == null) {
            refreshCustomResourceDefinitions();
            found = findCustomResourceDefinition(apiVersion, kind);
        }
        return found;
    }

    private CustomResourceDefinition findCustomResourceDefinition(String apiVersion, String kind) throws Exception {
        return getCustomResourceDefinitions().stream()
                .filter(crd -> crd.getSpec().getKind().equalsIgnoreCase(kind) && crd.getSpec().getApiVersion().equalsIgnoreCase(apiVersion))
                .findFirst().orElse(null);
    }

    public List<ResourceSchema> getResourceSchemas() throws Exception {
        return resourceSchemas.get().items;
    }

    /**
     * Returns a compiled schema, compiling it once for each load of the schemas that it can refer to.
     *
     * @param schema    the text of the schema, which must be one that a resource holds, as each is kept
     * @param compilers returns the compiler for a list of schemas
     */
    JsonSchema getCompiledSchema(String schema, Function<List<ResourceSchema>, Function<String, JsonSchema>> compilers) throws Exception {
        return resourceSchemas.get().compile(schema, compilers);
    }

    public ResourceSchema getResourceSchema(String name) throws Exception {
        return getResourceSchemas().stream().filter(schema -> schema.getMetadata().getName().equals(name)).findFirst().orElse(null);
    }

    public Cryptograph getCryptograph(String name) throws Exception {
        return getCryptograph("default", name);
    }

    public Cryptograph getCryptograph(String namespace, String name) throws Exception {
        return cryptographs.get().get(key(namespace, name));
    }

    public Role getRole(String name) throws Exception {
        return getRole("default", name);
    }

    public Role getRole(String namespace, String name) throws Exception {
        return roles.get().get(key(namespace, name));
    }

    /**
     * Returns the role bindings by each {@code apiGroup/kind} (either may be {@code *}) that their role covers.
     *
     * @return the role bindings by what they cover
     * @throws Exception if the roles or role bindings cannot be loaded
     */
    public Map<String, List<RoleBinding>> getRoleBindingsKindXRefMap() throws Exception {
        return roleBindings.get();
    }

    private Map<String, List<RoleBinding>> loadRoleBindings() throws Exception {
        var map = new TreeMap<String, List<RoleBinding>>(String.CASE_INSENSITIVE_ORDER);
        for (var roleBinding : query(RoleBinding.class)) {
            var metadata = roleBinding.getMetadata();
            var roleName = roleBinding.getSpec().getRoleRef().getName();
            var role = getRole(metadata.getNamespace(), roleName);
            if (role == null) {
                // It grants nothing, and which kinds it covered is unknown without the role.
                logger.warn("Ignoring RoleBinding {}: its role {} doesn't exist.", key(metadata.getNamespace(), metadata.getName()), roleName);
                continue;
            }
            for (var rule : role.getSpec().getRules()) {
                for (String kind : rule.getResources()) {
                    addByKind(map, rule.getApiGroups(), List.of(getCanonicalKind(kind)), roleBinding);
                }
            }
        }
        return Collections.unmodifiableMap(map);
    }

    private static <T> void addByKind(Map<String, List<T>> map, List<String> apiGroups, List<String> kinds, T binding) {
        for (var kind : kinds) {
            for (var apiGroup : apiGroups) {
                var bindings = map.computeIfAbsent(String.format("%s/%s", apiGroup, kind), k -> new ArrayList<>());
                if (bindings.stream().noneMatch(b -> b == binding)) bindings.add(binding);
            }
        }
    }

    private static <T> List<T> forKind(Map<String, List<T>> map, String apiVersion, String kind) {
        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));
        var bindings = new ArrayList<T>();
        for (var ref : List.of("*/*", apiGroup + "/*", "*/" + kind, apiGroup + "/" + kind)) {
            bindings.addAll(map.getOrDefault(ref, List.of()));
        }
        return bindings;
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
        return forKind(roleBindings.get(), apiVersion, kind);
    }

    public ResourceLogPolicy getResourceLogPolicy(String name) throws Exception {
        return getResourceLogPolicy("default", name);
    }

    public ResourceLogPolicy getResourceLogPolicy(String namespace, String name) throws Exception {
        return resourceLogPolicies.get().get(key(namespace, name));
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindings() throws Exception {
        return resourceLogPolicyBindings.get().items();
    }

    private ResourceLogPolicyBindings loadResourceLogPolicyBindings() throws Exception {
        var items = query(ResourceLogPolicyBinding.class);
        var map = new HashMap<String, List<ResourceLogPolicyBinding>>();
        for (var binding : items) {
            for (var rule : binding.getSpec().getRules()) {
                addByKind(map, rule.getApiGroups(), rule.getResources(), binding);
            }
        }
        return new ResourceLogPolicyBindings(items, map);
    }

    public List<ResourceLogPolicyBinding> getResourceLogPolicyBindingsForKind(String apiVersion, String kind) throws Exception {
        return forKind(resourceLogPolicyBindings.get().byKind(), apiVersion, kind);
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

    private ResourceIndexPolicies loadResourceIndexPolicies() throws Exception {
        var byKey = new HashMap<String, ResourceIndexPolicy>();
        var columns = new HashMap<String, String>();
        for (var policy : query(ResourceIndexPolicy.class)) {
            for (var key : resourceIndexPolicyKeys(policy)) {
                byKey.put(String.format("%s.default", key), policy);
                for (ResourceIndexPolicySpecItem item : policy.getSpec().getItems()) {
                    columns.put(String.format("%s.%s", key, item.getName()), item.getColumn());
                }
            }
        }
        return new ResourceIndexPolicies(byKey, columns);
    }

    /**
     * Returns the index policy registered under a key: a metadata name or a qualified key.
     */
    public ResourceIndexPolicy getResourceIndexPolicy(String name) throws Exception {
        return resourceIndexPolicies.get().byKey().get(String.format("%s.default", name));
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
        if (StringUtils.isEmpty(apiVersion) || StringUtils.isEmpty(kind)) return kind;
        var policies = resourceIndexPolicies.get().byKey();
        var qualified = qualifiedResourceIndexPolicyName(apiVersion, kind);
        if (policies.containsKey(String.format("%s.default", qualified))) return qualified;
        var bare = policies.get(String.format("%s.default", kind));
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
        var columns = resourceIndexPolicies.get().columns();
        var column = columns.get(String.format("%s.%s", StringUtils.isNotEmpty(kind) ? kind : "null", name));
        if (column == null && StringUtils.isNotEmpty(kind))
            column = columns.get(String.format("%s.%s", qualifiedResourceIndexPolicyName(DEFAULT_INDEX_POLICY_API_VERSION, kind), name));
        return column;
    }

    /**
     * Drops everything cached, forcing a full reload on next access.
     */
    public void clear() {
        if (publications != null) publications.configurationChanged();
        apiGroups.clear();
        aliases.clear();
        namespaces.clear();
        customResourceDefinitions.clear();
        resourceSchemas.clear();
        cryptographs.clear();
        roles.clear();
        roleBindings.clear();
        clearResourceLogPolicyCaches();
        resourceIndexPolicies.clear();
        for (var list : TypeRevision.values()) snapshot(list).release();
    }

    public void clearResourceLogPolicyCaches() {
        resourceLogPolicies.clear();
        resourceLogPolicyBindings.clear();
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
