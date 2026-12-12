package org.chthonios.iac.service;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.rbac.Role;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;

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

    private final Logger logger = LoggerFactory.getLogger(ResourceAuthenticator.class);

    private final ResourceRegistry resourceRegistry;
    private final ResourceLocalCache resourceLocalCache;
    private final EncryptionService encryptionService;
    private final ObjectMapper objectMapper;

    /**
     * Creates a new {@code ResourceAuthenticator}.
     *
     * @param resourceRegistry    registry used to resolve canonical kind names
     * @param resourceLocalCache  cache used to look up role bindings, roles, and cryptographs
     * @param encryptionService   service used to digest passphrases for cryptograph verification
     * @param objectMapper        Jackson mapper for deserialising authentication details
     */
    public ResourceAuthenticator(ResourceRegistry resourceRegistry, ResourceLocalCache resourceLocalCache, EncryptionService encryptionService, ObjectMapper objectMapper) {
        this.resourceRegistry = resourceRegistry;
        this.resourceLocalCache = resourceLocalCache;
        this.encryptionService = encryptionService;
        this.objectMapper = objectMapper;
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
     * @throws org.chthonios.core.lang.UnauthorisedAccessException if no matching authorised subject is found
     * @throws Exception if cache loading or passphrase digesting fails
     */
    public void authenticateResource(String apiVersion, String kind, String namespace, String name, String verb) throws Exception {

        // grab the auth, subject and passphrase for authorization
        var authString = ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS);
        var auth = StringUtils.isNotEmpty(authString) ? objectMapper.readValue(authString, AuthenticationDetails.class) : null;
        var subject = ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT);
        var passphrase =  ThreadLocalState.headers.get().get(IAM_PASSPHRASE);
        ThreadLocalState.headers.get().put(IAM_CRYPTOGRAPH,null);

        // grab the kind and apiGroup for this resource to match against role rules
        var apiGroup = apiVersion.substring(0, apiVersion.lastIndexOf("/"));

        // fetch matching role bindings for this resources kind,
        // -----------------------------------------------------
        //  How does this account for Global, and namespace scoped??? This is just kind related, not NS
        var roleBindings = resourceLocalCache.getRoleBindingsForKind(apiVersion, kind);

        // bindings in a parent namespace apply hierarchically.
        var parents = resourceLocalCache.getNamespaceParents(namespace);

        // if none covers this namespace, no auth is required
        if (ObjectUtils.isNotEmpty(roleBindings) && roleBindings.stream().anyMatch(
                rb -> covers(rb.getMetadata().getNamespace(), namespace, parents))) {

            // default allow the verb (operation), unless a rule is matched and auth check fails
            var ruleMatched = false;
            for (var roleBinding : roleBindings) {
                var roleRef = roleBinding.getSpec().getRoleRef();

                if (StringUtils.isEmpty(namespace) || "default".equals(namespace) ||
                        covers(roleBinding.getMetadata().getNamespace(), namespace, parents)) {

                    // fetch the role bound by its reference (roles in the default namespace are considered "global"
                    //  -- and operate against ALL namespaces, not just the default.
                    Role role = null;
                    if (ObjectUtils.isNotEmpty(roleBinding.getMetadata().getNamespace())) {
                        role = resourceLocalCache.getRole(roleBinding.getMetadata().getNamespace(), roleRef.getName());
                    } else {
                        role = resourceLocalCache.getRole(roleRef.getName());
                    }
                    // check this resources apiGroup, kind and name against each role rule
                    for (var rule : role.getSpec().getRules()) {
                        for (var ruleResource : rule.getResources()) {
                            for (var ruleApiGroup : rule.getApiGroups()) {
                                for (var ruleVerb : rule.getVerbs()) {

                                    // if this resource "matches" a rule (apiGroup, kind, verb and (optionally) name), check the auth for it
                                    if ("*".equals(ruleApiGroup) || apiGroup.equalsIgnoreCase(ruleApiGroup)) {
                                        if ("*".equals(ruleResource) || kind.equalsIgnoreCase(resourceRegistry.getCanonicalKind(ruleResource))) {
                                            if ("*".equals(ruleVerb) || Objects.equals(ruleVerb, verb)) {

                                                if (ObjectUtils.isEmpty(rule.getResourceNames()) || rule.getResourceNames().stream().anyMatch("*"::equalsIgnoreCase) || rule.getResourceNames().stream().anyMatch(name::equalsIgnoreCase)) {
                                                    // Only fail the auth if the check has matched apiGroup+kind+verb+name (allowing for wildcards)
                                                    ruleMatched = true;

                                                    // for each subject (user, group or cryptograph) in the rolebinding, auth the matched rule
                                                    for (var ruleSubject : roleBinding.getSpec().getSubjects()) {

                                                        // if the subject is a cryptograph, then  check the passphrase provided via ThreadLocalState.headers
                                                        if (ruleSubject.getKind().equalsIgnoreCase("cryptograph")) {
                                                            Cryptograph cryptograph = null;

                                                            if (ObjectUtils.isNotEmpty(roleBinding.getMetadata().getNamespace())) {
                                                                cryptograph = resourceLocalCache.getCryptograph(roleBinding.getMetadata().getNamespace(), ruleSubject.getName());

                                                            } else {
                                                                cryptograph = resourceLocalCache.getCryptograph(ruleSubject.getName());
                                                            }
                                                            if (ObjectUtils.isNotEmpty(cryptograph)) {
                                                                if (cryptograph.getSpec().getKey().equals(
                                                                        encryptionService.digest(
                                                                                cryptograph.getSpec().getSalt(),
                                                                                cryptograph.getSpec().getIterations(),
                                                                                cryptograph.getSpec().getDigestAlgorithm(),
                                                                                passphrase
                                                                        )
                                                                )) {
                                                                    String cryptographRef = String.format("%s.%s",cryptograph.getMetadata().getName(),StringUtils.isNotEmpty(cryptograph.getMetadata().getNamespace()) ? cryptograph.getMetadata().getNamespace() : "default");
                                                                    ThreadLocalState.headers.get().put(IAM_CRYPTOGRAPH,cryptographRef);
                                                                    return;
                                                                }
                                                            }
                                                        }

                                                        // if the subject is a user, then  check the subject provided via ThreadLocalState.headers
                                                        if (ruleSubject.getKind().equalsIgnoreCase("user") && StringUtils.isNotEmpty(subject) && ruleSubject.getName().equalsIgnoreCase(subject)) {
                                                            return;
                                                        }

                                                        // if the subject is a group, then  check the roles(groups)  provided via ThreadLocalState.headers authdetails
                                                        if (ruleSubject.getKind().equalsIgnoreCase("group")) {
                                                            if (ruleSubject.getName().equalsIgnoreCase("system:authenticated") && ObjectUtils.isNotEmpty(auth)){
                                                                return;
                                                            }
                                                            if (ruleSubject.getName().equalsIgnoreCase("system:unauthenticated") && ObjectUtils.isEmpty(auth)){
                                                                return;
                                                            }
                                                            if (ObjectUtils.isNotEmpty(auth) && auth.roles().stream().anyMatch(ruleSubject.getName()::equalsIgnoreCase)){
                                                                return;
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // no subject was matched, means unauthorised
            if (ruleMatched) {
                if (StringUtils.isNotEmpty(subject) || StringUtils.isNotEmpty(passphrase)) {
                    throw new UnauthorisedAccessException(String.format("Unauthorised operation (%s) on %s/%s %s in namespace %s.", verb,
                            apiVersion,
                            kind,
                            name,
                            namespace)
                    );
                }
                throw new InvalidCredentialException("No credentials provided.");
            }
        }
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
