package org.chthonios.iac.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.ApiGroup;
import org.chthonios.iac.model.core.GlobalResource;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.controller.ResourceController;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.chthonios.core.conf.Components.IAC_API_VERSIONS_PACKAGE_MAP;

/**
 * Registry for resolving IAC resource types, controllers, API versions, and canonical kind names.
 *
 * <p>Provides the mapping from {@code apiVersion/kind} strings to Java classes and from kind
 * aliases to their canonical kind names. Custom resource definitions are queried from
 * {@link ResourceLocalCache} as a fallback when a built-in class mapping is not found.
 * Also confirms that a requested verb is supported for a given kind against the registered
 * {@link ApiGroup} configuration.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceRegistry implements ApplicationContextAware {

    private static final Set<String> PUBLICATION_KINDS = Set.of(
            "CloudEventDestination", "ResourcePublicationPolicy", "ResourcePublicationPolicyBinding");
    private static final Set<String> SCOPE_KINDS = Set.of(
            "ResourceScope", "ResourceScopeBinding", "ResourceScopePolicy", "ResourceScopePolicyBinding");
    private static final Set<String> PUBLICATION_FIELDS = Set.of("apiVersion", "kind", "metadata", "spec");
    private static final Set<String> METADATA_FIELDS = Set.of("name", "namespace", "labels", "annotations");

    private final Map<String, String> apiVersionPackageMap;
    private final ObjectMapper objectMapper;

    ApplicationContext applicationContext;

    @Autowired
    public ResourceRegistry(ObjectMapper objectMapper, @Qualifier (IAC_API_VERSIONS_PACKAGE_MAP) Map<String, String> apiVersionPackageMap) {
        this.objectMapper = objectMapper;
        this.apiVersionPackageMap = apiVersionPackageMap;
    }

    public <T extends Resource> List<T> convertResourceTypes(Object object) throws Exception {
        return switch (object) {
            case List<?> list -> {
                for (var item : list) validateDeclarationEnvelope(item);
                yield convertResourceTypes(objectMapper.convertValue(list, new TypeReference<>(){}));
            }
            case Resource resource -> List.of(convertResourceType(resource));
            case HashMap<?, ?> map -> List.of(convertResourceType(map));
            default -> throw new BadRequestException("Cannot convert non-Resource(s) to Resource subclass");
        };
    }

    public <T extends Resource> List<T> convertResourceTypes(List<Resource> resources) throws Exception {
        List<T> specificResources = new ArrayList<>();

        for (var r : resources) {
            if (r == null) throw new BadRequestException("Cannot convert null resource to Resource (or subclass)");
            specificResources.add(convertResourceType(r));
        }

        return specificResources;
    }

    public <T extends Resource> T convertResourceType(Object object) throws Exception {
        return switch (object) {
            case Resource resource -> convertResourceType(resource);
            case HashMap<?, ?> map -> {
                validateDeclarationEnvelope(map);
                yield convertResourceType(objectMapper.convertValue(map, Resource.class));
            }
            default -> throw new BadRequestException("Cannot convert non-Resource(s) to Resource (or subclass)");
        };
    }

    /** Returns whether a kind configures CloudEvent publication. */
    static boolean isPublicationKind(String apiVersion, String canonicalKind) {
        return "iac.chthonios.org/v1".equals(apiVersion)
                && PUBLICATION_KINDS.stream().anyMatch(kind -> kind.equalsIgnoreCase(canonicalKind));
    }

    // Generic Resource conversion discards unknown properties. Check the original envelope first
    // so a misplaced restriction cannot become an unrestricted policy before schema validation.
    private static void validateDeclarationEnvelope(Object input) throws BadRequestException {
        if (!(input instanceof Map<?, ?> map) || !"iac.chthonios.org/v1".equals(map.get("apiVersion"))
                || !(map.get("kind") instanceof String kind) || !PUBLICATION_KINDS.contains(kind) && !SCOPE_KINDS.contains(kind)) return;
        if (!PUBLICATION_FIELDS.containsAll(map.keySet())
                || (map.get("metadata") instanceof Map<?, ?> metadata && !METADATA_FIELDS.containsAll(metadata.keySet()))) {
            throw new BadRequestException("Unexpected field in " + kind + " envelope");
        }
    }

    public <T extends Resource> T convertResourceType(Resource resource) throws Exception {
        if (resource.apiVersion == null || resource.kind == null) throw new BadRequestException("Cannot convert non-Resource to Resource (or subclass)");
        return objectMapper.convertValue(resource, getResourceType(resource.apiVersion, resource.kind));
    }

    public Resource clone(Resource resource) throws Exception {
        return convertResourceType(resource);
    }

    public <T extends Resource> Class<T> getResourceType(String apiVersion, String kind) throws Exception {
        try {
            @SuppressWarnings("unchecked")
            Class<T> clazz = (Class<T>) Class.forName(String.format("org.chthonios.iac.%s.%s", apiVersionPackageMap.get(apiVersion), kind));
            return clazz;
        } catch (ClassNotFoundException e) {
            @SuppressWarnings("unchecked")
            Class<T> crdType = (Class<T>) customResourceType(apiVersion, kind);
            if (crdType != null)
                return crdType;
            else
                throw new BadRequestException(String.format("Could not find Resource subclass or CRD for '%s/%s'", apiVersion, kind));
        }
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    public ResourceController getController(String apiVersion, String kind) throws Exception {
        var k = kind != null ? kind : "";
        var v = StringUtils.isNotEmpty(apiVersion) ? apiVersion : getApiVersion(k);
        try {
            return applicationContext.getBean(v + "/" + k.toLowerCase() + "/controller", ResourceController.class);
        } catch (BeansException e) {
            return getControllerFactory().customResourceControllerFactory(v, k);
        }
    }

    public ResourceControllerFactory getControllerFactory(){
        return applicationContext.getBean(ResourceControllerFactory.class);
    }

    public ResourceService getResourceService() {
        return applicationContext.getBean("resourceService",ResourceService.class);
    }

    public ResourceRepository getResourceRepository() {
        return applicationContext.getBean(ResourceRepository.class);
    }

    public ResourceLocalCache getResourceLocalCache() {
        return applicationContext.getBean(ResourceLocalCache.class);
    }

    public String getApiVersion(String kind) throws Exception {
        return customResourceApiVersion(kind);
    }

    /** Resolve unqualified names against the same candidates used for role validation. */
    public String customResourceApiVersion(String kind) throws Exception {
        return resolveApiVersion(getCanonicalKind(kind), false);
    }

    /** Typed repository reads must not depend on loading aliases or CRDs from that repository. */
    public String apiVersionForType(Class<? extends Resource> type) {
        return apiVersionPackageMap.entrySet().stream()
                .filter(entry -> type.getPackageName().equals("org.chthonios.iac." + entry.getValue()))
                .map(Map.Entry::getKey).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No API version registered for " + type.getName()));
    }

    /** Returns the API version of a built-in kind, ignoring case. */
    public static String builtInApiVersion(String kind) {
        return switch (kind.toLowerCase(Locale.ROOT)) {
            case "configmap",
                 "pod",
                 "service" -> "v1";
            case "aliases",
                 "apigroup",
                 "cloudeventdestination",
                 "cryptograph",
                 "customresourcedefinition",
                 "doc",
                 "document",
                 "event",
                 "expression",
                 "namespace",
                 "producer",
                 "resource",
                 "resourceindexpolicy",
                 "resourcescope",
                 "resourcescopebinding",
                 "resourcescopepolicy",
                 "resourcescopepolicybinding",
                 "resourcepublicationpolicy",
                 "resourcepublicationpolicybinding",
                 "resourcelogpolicy",
                 "resourcelogpolicybinding",
                 "resourceschema",
                 "route",
                 "ruleset",
                 "rulesession",
                 "predicate",
                 "template"-> "iac.chthonios.org/v1";
            case "authorizationpolicy" -> "security.istio.io/v1beta1";
            case "serviceentry" -> "networking.istio.io/v1alpha3";
            case "role",
                 "rolebinding" -> "rbac.chthonios.org/v1";
            default -> null;
        };
    }

    public String getCanonicalKind(String kind) throws Exception {
        return getResourceLocalCache().getCanonicalKind(kind);
    }

    public Class<? extends Resource> customResourceType(String apiVersion, String kind) throws Exception {
        var crd = getResourceLocalCache().getCustomResourceDefinition(apiVersion, kind);
        if (crd == null) {
            return null;
        }
        return crd.getSpec().isGlobal() ? GlobalResource.class : Resource.class;
    }

    private String resolveApiVersion(String kind, boolean refreshed) throws Exception {
        var apiVersions = getResourceLocalCache().getApiVersions();
        var cached = apiVersions.get(kind);
        if (cached instanceof BadRequestException bre) throw bre;
        if (cached instanceof String apiVersion) return apiVersion;

        var candidates = definedVersions(kind);
        if (candidates.size() > 1) {
            var err = new BadRequestException("Ambiguous unspecified apiVersion found for %s, candidates are %s."
                    .formatted(kind, candidates));
            apiVersions.put(kind, err);
            throw err;
        }
        if (candidates.size() == 1) {
            apiVersions.put(kind, candidates.getFirst());
            return candidates.getFirst();
        }

        var crds = getResourceLocalCache().getCustomResourceDefinitions();
        var kinds = new ArrayList<String>();
        var apis = new ArrayList<String>();
        for (var crd : crds) {
            if (ObjectUtils.isNotEmpty(crd.getSpec().getAliases()) && crd.getSpec().getAliases().stream().anyMatch(alias -> alias.equalsIgnoreCase(kind))) {
                kinds.add(crd.getSpec().getKind());
                apis.add(crd.getSpec().getApiVersion());
            }
        }
        if (kinds.size() > 1) {
            var err = new BadRequestException(String.format("Ambiguous unspecified apiVersion found for %s, candidates are [%s].", kind, apis));
            apiVersions.put(kind, err);
            throw err;
        }
        if (kinds.size() == 1) {
            apiVersions.put(kind, apis.getFirst());
            return apis.getFirst();
        }
        if (!refreshed) {
            // it may have been created by another instance, whose event hasn't arrived
            getResourceLocalCache().refreshCustomResourceDefinitions();
            return resolveApiVersion(kind, true);
        }
        apiVersions.put(kind, "iac.chthonios.org/v1");
        return "iac.chthonios.org/v1";
    }

    /** Includes both the built-in version and any CRDs with the same canonical kind. */
    private List<String> definedVersions(String kind) throws Exception {
        var versions = new ArrayList<String>();
        var builtin = builtInApiVersion(kind);
        if (builtin != null) versions.add(builtin);
        for (var crd : getResourceLocalCache().getCustomResourceDefinitions()) {
            var spec = crd.getSpec();
            if (spec.getKind().equalsIgnoreCase(kind) && !versions.contains(spec.getApiVersion())) {
                versions.add(spec.getApiVersion());
            }
        }
        return versions;
    }

    /** Lists all candidates for role validation, retaining the legacy fallback for unknown kinds. */
    public List<String> getApiVersions(String kind) throws Exception {
        var canonical = getCanonicalKind(kind);
        var versions = definedVersions(canonical);
        if (versions.isEmpty()) {
            try {
                versions.add(getApiVersion(canonical));
            } catch (BadRequestException ignored) {
                // An ambiguous alias alone cannot identify a kind.
            }
        }
        return versions;
    }

    public void confirmVerbSupported(String kind, String verb) throws Exception {
        confirmVerbSupported(null, kind, verb);
    }

    /**
     * Confirms the verb is supported for a kind. When the caller knows the apiVersion (from the request or
     * the resource) it is used as is; only when it's empty is it resolved from the kind, which fails for a
     * kind defined in more than one API group.
     *
     * @param apiVersion the API version, may be empty
     * @param kind       the kind
     * @param verb       the verb
     */
    public void confirmVerbSupported(String apiVersion, String kind, String verb) throws Exception {
        if (StringUtils.isEmpty(apiVersion)) apiVersion = getApiVersion(kind);
        confirmVerbSupported(getResourceLocalCache(), apiVersion, kind, verb);
    }

    /** Check the qualified verb using the caller's isolated authority snapshot. */
    public static void confirmVerbSupported(ResourceLocalCache cache, String apiVersion, String kind, String verb)
            throws Exception {
        var group = apiVersion.substring(0, apiVersion.lastIndexOf("/"));
        var version = apiVersion.substring(apiVersion.lastIndexOf("/") + 1);
        ApiGroup apiGroup = null;
        try {
            apiGroup = cache.findApiGroup(group);
        } catch (ResourceNotFoundException rnf){
            // if the ApiGroup is not found, then allow the verb and delegate to the in-built controller verbs
            return;
        }
        var matchingVersions = apiGroup.getSpec().getVersions().stream().filter(v -> v.getPath().equalsIgnoreCase(version)).toList();
        if (!matchingVersions.isEmpty()) {
            var resource = matchingVersions.getFirst().getResources().stream().filter(r -> r.getKind().equalsIgnoreCase(kind)).toList();
            if (!resource.isEmpty() && resource.getFirst().getVerbs().stream().noneMatch(v -> v.equalsIgnoreCase(verb)))
                throw new BadRequestException(String.format("%s not supported for %s/%s", verb.substring(0, 1).toUpperCase() + verb.substring(1), apiVersion, kind));
        }
    }
}
