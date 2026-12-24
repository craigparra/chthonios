package org.chthonios.iac.service;

import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.lang.InteractiveLoginRequiredException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.rbac.Role;
import org.chthonios.iac.model.rbac.RoleBindingSpec;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Objects;

import static org.chthonios.core.bus.Headers.*;

/**
 * Enforces RBAC authentication for IAC resource operations.
 *
 * <p>Evaluates the current request's subject, groups, and optional passphrase (via
 * {@link org.chthonios.core.lang.ThreadLocalState}) against the role bindings and
 * roles cached in {@link ResourceLocalCache}. Throws
 * {@link org.chthonios.core.lang.UnauthorisedAccessException} when no matching
 * subject is found for the requested operation.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceAuthenticator {

    @FunctionalInterface
    private interface KindResolver {
        /** Returns the canonical spelling of a kind. */
        String canonical(String kind) throws Exception;
    }

    private final KindResolver kinds;
    private final ResourceLocalCache resourceLocalCache;
    private final EncryptionService encryptionService;
    private final ObjectMapper objectMapper;
    private final GroupLookup groups;
    /** Private to one coordinated read. Direct matches never need an external lookup. */
    private static final class Membership {
        final AuthenticationDetails caller;
        private Set<String> effective;

        Membership(AuthenticationDetails caller) { this.caller = caller; }

        /** Returns the caller's groups, looking them up once and keeping them for later checks. */
        Set<String> resolve(GroupLookup groups) throws Exception {
            if (effective == null) effective = Set.copyOf(groups.freshGroups(caller));
            return effective;
        }
    }
    private final Membership membership;

    /**
     * Creates a new {@code ResourceAuthenticator}.
     *
     * @param resourceRegistry    registry used to resolve canonical kind names
     * @param resourceLocalCache  cache used to look up role bindings, roles, and cryptographs
     * @param encryptionService   service used to digest passphrases for cryptograph verification
     * @param objectMapper        Jackson mapper for deserialising authentication details
     * @param groups              lookup for memberships needed by matching RoleBindings
     */
    @org.springframework.beans.factory.annotation.Autowired
    public ResourceAuthenticator(ResourceRegistry resourceRegistry, ResourceLocalCache resourceLocalCache,
                                 EncryptionService encryptionService, ObjectMapper objectMapper, GroupLookup groups) {
        this(resourceRegistry::getCanonicalKind, resourceLocalCache, encryptionService, objectMapper, groups, null);
    }

    private ResourceAuthenticator(KindResolver kinds, ResourceLocalCache resourceLocalCache,
                                  EncryptionService encryptionService, ObjectMapper objectMapper, GroupLookup groups,
                                  Membership membership) {
        this.kinds = kinds;
        this.resourceLocalCache = resourceLocalCache;
        this.encryptionService = encryptionService;
        this.objectMapper = objectMapper;
        this.groups = groups;
        this.membership = membership;
    }

    /** Read aliases, roles, bindings and parents anew inside the current transaction. */
    public ResourceAuthenticator authorityView(int limit) {
        var view = resourceLocalCache.authorityView(limit);
        return new ResourceAuthenticator(view::getCanonicalKind, view, encryptionService, objectMapper, groups, null);
    }

    /** Pin the checked caller and resolve fresh groups at most once for the entire operation. */
    public ResourceAuthenticator operationAuthority(int limit, String verb) throws Exception {
        return operationAuthority(resourceLocalCache.authorityView(limit), verb);
    }

    /** Recheck expiring credentials and external membership against the frozen IAC rows. */
    public ResourceAuthenticator recheckAuthority(String verb) throws Exception {
        if (membership == null) throw new IllegalStateException("Expected an operation authority view");
        return operationAuthority(resourceLocalCache, verb);
    }

    private static boolean scopeRead(String verb) {
        return "observe".equals(verb) || "enumerate".equals(verb) || "coverage".equals(verb);
    }

    private ResourceAuthenticator operationAuthority(ResourceLocalCache cache, String verb) throws Exception {
        var caller = requireScope(scopeRead(verb) ? "get" : verb);
        if (caller != null && (caller.expires() <= System.currentTimeMillis()
                || caller.evidenceExp() != null && caller.evidenceExp() <= java.time.Instant.now().getEpochSecond()))
            throw new UnauthorisedAccessException();
        return new ResourceAuthenticator(cache::getCanonicalKind, cache, encryptionService, objectMapper, groups,
                new Membership(caller));
    }

    /** Pin bounded IAC rows for authorising later-discovered effective writes. */
    public void freezeAuthority() throws Exception {
        resourceLocalCache.freezeAuthority();
    }

    /** Use one effective membership snapshot for all checks and the private pagination fingerprint. */
    public record PageAuthority(ResourceAuthenticator authenticator, ResourceLocalCache cache, Set<String> groups) {}

    /**
     * Returns a view of the caller's permissions, fixed for reading one page. It looks up groups only when a role
     * binding names an external one.
     */
    public PageAuthority pageAuthority(int limit) throws Exception {
        var view = operationAuthority(limit, "enumerate");
        var cache = view.resourceLocalCache;
        var caller = view.membership.caller;
        boolean external = caller != null && cache.getRoleBindingsKindXRefMap().values().stream()
                .flatMap(List::stream).distinct().flatMap(binding -> binding.getSpec().getSubjects().stream())
                .anyMatch(subject -> RoleBindingSpec.validSubject(subject) && "Group".equalsIgnoreCase(subject.getKind())
                        && !"system:authenticated".equalsIgnoreCase(subject.getName())
                        && !"system:unauthenticated".equalsIgnoreCase(subject.getName()));
        Set<String> effective = external ? view.membership.resolve(groups) : Set.of();
        return new PageAuthority(view, cache, effective);
    }

    /**
     * Validates that the current thread's subject is authorised to perform {@code verb} on the
     * specified resource, checking all matching role bindings hierarchically across namespaces.
     *
     * @param apiVersion the API version of the resource
     * @param kind       the resource kind
     * @param namespace  the target namespace (SQL-normalised)
     * @param name       the resource name
     * @param verb       the operation verb (e.g. {@code get}, {@code create}, {@code delete})
     * @throws UnauthorisedAccessException if a scope is missing or the caller has no matching binding
     * @throws InteractiveLoginRequiredException if an anonymous caller could sign in to satisfy a rule
     * @throws InvalidCredentialException if a binding needs credentials and none were supplied
     * @throws org.chthonios.core.lang.ServiceUnavailableException if a required membership check fails
     * @throws Exception if cache loading or passphrase digesting fails
     */
    public void authenticateResource(String apiVersion, String kind, String namespace, String name, String verb) throws Exception {

        var headers = ThreadLocalState.headers.get();
        String passphrase = headers.get(IAM_PASSPHRASE);
        headers.put(IAM_CRYPTOGRAPH, null);
        boolean read = "iac.chthonios.org/v1".equals(apiVersion) && "ResourceScope".equalsIgnoreCase(kind)
                && scopeRead(verb);
        var caller = requireScope(read ? "get" : verb);
        if (membership != null && !Objects.equals(membership.caller, caller))
            throw new UnauthorisedAccessException();

        kind = kinds.canonical(kind);
        var bindings = resourceLocalCache.getRoleBindingsForKind(apiVersion, kind);
        var parents = resourceLocalCache.getNamespaceParents(namespace);
        if (bindings.stream().noneMatch(rb -> covers(rb.getMetadata().getNamespace(), namespace, parents))) {
            return;
        }

        String apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));
        var allowedGroups = new HashSet<String>();
        boolean ruleMatched = false;
        boolean userAllowed = false;
        for (var binding : bindings) {
            String owner = binding.getMetadata().getNamespace();
            if (!covers(owner, namespace, parents)) {
                continue;
            }
            var role = resourceLocalCache.getRole(owner, binding.getSpec().getRoleRef().getName());
            if (!matches(role, apiGroup, kind, name, verb)) {
                continue;
            }
            ruleMatched = true;
            for (var subject : binding.getSpec().getSubjects()) {
                // Keep the rule in force even if a legacy binding contains an invalid subject.
                if (!RoleBindingSpec.validSubject(subject)) continue;
                String candidate = subject.getName();
                if ("Cryptograph".equalsIgnoreCase(subject.getKind())) {
                    if (StringUtils.isNotEmpty(passphrase) && matchesPassphrase(owner, candidate, passphrase)) return;
                } else if ("User".equalsIgnoreCase(subject.getKind())) {
                    if (caller != null && matchesUser(candidate, caller)) return;
                    // Machine subjects may be qualified by a realm.
                    if (!candidate.startsWith("client:") && !candidate.contains(":client:")) userAllowed = true;
                } else if ("Group".equalsIgnoreCase(subject.getKind())) {
                    String group = lower(candidate);
                    if ("system:authenticated".equals(group)) {
                        if (caller != null) return;
                        userAllowed = true;
                    } else if ("system:unauthenticated".equals(group)) {
                        if (caller == null) return;
                    } else {
                        userAllowed = true;
                        if (caller != null) allowedGroups.add(group);
                    }
                }
            }
        }
        if (!ruleMatched) return;
        // Ask IAM only after every chance of a direct match. An unavailable lookup must propagate as a 503.
        if (!allowedGroups.isEmpty()) {
            var effective = membership == null ? groups.groups(caller) : membership.resolve(groups);
            if (effective.stream().anyMatch(group -> allowedGroups.contains(lower(group)))) return;
        }
        if (caller == null && StringUtils.isEmpty(passphrase)) {
            if (userAllowed && passphrase == null) throw new InteractiveLoginRequiredException();
            throw new InvalidCredentialException("No credentials provided.");
        }
        throw new UnauthorisedAccessException("Unauthorised operation (%s) on %s/%s %s in namespace %s."
                .formatted(operation(verb), apiVersion, kind, name, namespace));
    }

    /**
     * Returns whether the caller may list anything of a kind, so that a list the caller may see nothing of can be
     * refused before its query. A page's count and continue flag would otherwise say what it holds.
     *
     * @param namespace the namespace to list, or null for all of them
     */
    public boolean mayList(String apiVersion, String kind, String namespace) throws Exception {
        var bindings = resourceLocalCache.getRoleBindingsForKind(apiVersion, kinds.canonical(kind));
        // Any other namespace has only the bindings of these, which cover it from above.
        var namespaces = new LinkedHashSet<String>();
        namespaces.add(StringUtils.defaultIfEmpty(namespace, "default"));
        for (var binding : bindings) {
            String owner = StringUtils.defaultIfEmpty(binding.getMetadata().getNamespace(), "default");
            if (namespace == null) namespaces.add(owner);
            // A rule for named resources depends on each name, so leave it to the check on each resource.
            for (var rule : resourceLocalCache.getRole(owner, binding.getSpec().getRoleRef().getName()).getSpec().getRules()) {
                if (ObjectUtils.isNotEmpty(rule.getResourceNames()) && !rule.getResourceNames().contains("*")) return true;
            }
        }
        for (var candidate : namespaces) {
            try {
                authenticateResource(apiVersion, kind, candidate, "*", "list");
                return true;
            } catch (UnauthorisedAccessException | InvalidCredentialException e) {
                // try the next namespace
            }
        }
        return false;
    }

    private static boolean matchesUser(String candidate, AuthenticationDetails caller) {
        return caller.subject().startsWith("client:")
                ? candidate.equals(caller.name())
                : lower(candidate).equals(lower(caller.name()));
    }

    // One request creates or updates. Saying which would tell a caller without access whether the name is taken.
    private static String operation(String verb) {
        return "create".equals(verb) || "update".equals(verb) ? "create or update" : verb;
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** Scope operations require a checked identity even when IAC RBAC is unmanaged. */
    public void requireCaller(String verb) throws Exception {
        var caller = requireScope(verb);
        if (caller == null || caller.expires() <= System.currentTimeMillis()
                || caller.evidenceExp() != null && caller.evidenceExp() <= java.time.Instant.now().getEpochSecond())
            throw new InvalidCredentialException();
    }

    // Collection and dry-run paths also check the scope when no individual resource reaches a controller.
    /**
     * Requires {@code iac:write}, or {@code iac:read} for a get or list, when the caller has a token. Returns that
     * caller, or null without one.
     */
    AuthenticationDetails requireScope(String verb) throws UnauthorisedAccessException {
        String details = ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS);
        var caller = StringUtils.isEmpty(details) ? null : objectMapper.readValue(details, AuthenticationDetails.class);
        if (caller != null && !caller.has("iac:write")) {
            if (!"get".equals(verb) && !"list".equals(verb)) {
                throw new UnauthorisedAccessException("The operation requires iac:write.");
            }
            if (!caller.has("iac:read")) {
                throw new UnauthorisedAccessException("The operation requires iac:read or iac:write.");
            }
        }
        return caller;
    }

    private boolean matches(Role role, String apiGroup, String kind, String name, String verb) throws Exception {
        for (var rule : role.getSpec().getRules()) {
            if (rule.getApiGroups().stream().noneMatch(group -> "*".equals(group) || apiGroup.equalsIgnoreCase(group))
                    || !(rule.getVerbs().contains("*") || rule.getVerbs().contains(verb))) {
                continue;
            }
            var names = rule.getResourceNames();
            if (ObjectUtils.isNotEmpty(names) && !names.contains("*") && names.stream().noneMatch(n -> n.equalsIgnoreCase(name))) {
                continue;
            }
            for (String resource : rule.getResources()) {
                if ("*".equals(resource) || kind.equalsIgnoreCase(kinds.canonical(resource))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesPassphrase(String namespace, String name, String passphrase) throws Exception {
        var cryptograph = resourceLocalCache.getCryptograph(namespace, name);
        if (cryptograph == null) return false;
        var spec = cryptograph.getSpec();
        if (!spec.getKey().equals(encryptionService.digest(spec.getSalt(), spec.getIterations(),
                spec.getDigestAlgorithm(), passphrase))) {
            return false;
        }
        var metadata = cryptograph.getMetadata();
        ThreadLocalState.headers.get().put(IAM_CRYPTOGRAPH,
                metadata.getName() + "." + StringUtils.defaultIfEmpty(metadata.getNamespace(), "default"));
        return true;
    }

    /**
     * Whether a role binding in {@code bindingNamespace} covers {@code namespace}: the binding is global (no
     * namespace, or {@code default}), or is in that namespace or one of its ancestors. Ignores case, as resource
     * lookups do.
     */
    private static boolean covers(String bindingNamespace, String namespace, List<String> parents) {
        return StringUtils.isEmpty(bindingNamespace) ||
                "default".equalsIgnoreCase(bindingNamespace) ||
                bindingNamespace.equalsIgnoreCase(namespace) ||
                parents.stream().anyMatch(bindingNamespace::equalsIgnoreCase);
    }
}
