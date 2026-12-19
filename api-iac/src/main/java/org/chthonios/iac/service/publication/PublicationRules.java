package org.chthonios.iac.service.publication;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.chthonios.iac.service.ResourceRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/** Checks declarations both before storage and when building a routing snapshot. */
@Component
public class PublicationRules {
    private static final Pattern LABEL = Pattern.compile("[a-zA-Z0-9]([-a-zA-Z0-9]{0,61}[a-zA-Z0-9])?");
    private static final Pattern CONNECTION = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]*");
    private final ResourceRegistry registry;

    /** Creates the rules over the registry of kinds. */
    public PublicationRules(ResourceRegistry registry) {
        this.registry = registry;
    }

    /** Requires a destination to be qualified and to name a deployment connection. */
    public void validate(CloudEventDestination destination) throws BadRequestException {
        requireIdentity(destination, "CloudEventDestination");
        var spec = destination.getSpec();
        if (spec == null || spec.getConnectionRef() == null || !CONNECTION.matcher(spec.getConnectionRef()).matches()) {
            throw new BadRequestException("A destination requires a named deployment connection");
        }
    }

    /** Requires a policy to be global, with valid destinations, namespaces and rules. */
    public void validate(ResourcePublicationPolicy policy) throws Exception {
        requireIdentity(policy, "ResourcePublicationPolicy");
        var spec = policy.getSpec();
        if (!policy.getMetadata().getNamespace().isEmpty() || spec == null || empty(spec.getDestinations())) {
            throw new BadRequestException("A global publication policy requires destinations");
        }
        for (var ref : spec.getDestinations()) {
            if (ref == null || !label(ref.namespace()) || !label(ref.name())) {
                throw new BadRequestException("Each destination requires a namespace and name");
            }
        }
        if (spec.getNamespaces() != null && (spec.getNamespaces().isEmpty()
                || spec.getNamespaces().stream().anyMatch(ns -> !"*".equals(ns) && !label(ns)))) {
            throw new BadRequestException("Invalid namespace restriction");
        }
        if (spec.getRules() != null) validateRules(spec.getRules());
    }

    /** Returns the name of the policy that a binding refers to. Refuses any other reference. */
    public String policyName(ResourcePublicationPolicyBinding binding) throws BadRequestException {
        requireIdentity(binding, "ResourcePublicationPolicyBinding");
        var ref = binding.getSpec() == null ? null : binding.getSpec().getPolicyRef();
        if (ref == null || !"iac.chthonios.org".equals(ref.getApiGroup())
                || !"ResourcePublicationPolicy".equals(ref.getKind()) || !label(ref.getName())) {
            throw new BadRequestException("A binding must reference a global ResourcePublicationPolicy");
        }
        return ref.getName();
    }

    /** Requires a binding to stay within the policy it names. */
    public void validate(ResourcePublicationPolicy policy, ResourcePublicationPolicyBinding binding) throws Exception {
        validate(policy);
        if (!policyName(binding).equals(policy.getMetadata().getName())) {
            throw new BadRequestException("Binding references a different policy");
        }
        var spec = policy.getSpec();
        var namespace = Namespace.normalise(binding.getMetadata().getNamespace());
        if (spec.getNamespaces() != null && !allows(spec.getNamespaces(), namespace)) {
            throw new BadRequestException("Namespace outside publication policy");
        }
        var requested = binding.getSpec().getRules();
        validateRules(requested);
        if (spec.getRules() == null) return;
        // Each rule describes a Cartesian product. Combining columns from different grants
        // would implicitly permit combinations the administrator never selected.
        for (var rule : requested) {
            if (spec.getRules().stream().noneMatch(grant -> contains(grant, rule))) {
                throw new BadRequestException("Binding rule exceeds publication policy");
            }
        }
    }

    /** Returns whether a rule covers a verb on a resource. */
    public boolean matches(ResourceRule rule, Resource resource, String verb) throws Exception {
        if (rule == null || resource == null || resource.getMetadata() == null || resource.getApiVersion() == null
                || resource.getKind() == null || verb == null || verb.isBlank()) return false;
        var api = resource.getApiVersion();
        int separator = api.indexOf('/');
        return separator > 0 && separator < api.length() - 1 && separator == api.lastIndexOf('/')
                && allows(rule.getApiGroups(), api.substring(0, separator))
                && allows(rule.getResources(), registry.getCanonicalKind(resource.getKind()))
                && allows(rule.getVerbs(), verb)
                && (empty(rule.getResourceNames()) || allows(rule.getResourceNames(), resource.getMetadata().getName()));
    }

    private static boolean contains(ResourceRule grant, ResourceRule rule) {
        return covers(grant.getApiGroups(), rule.getApiGroups())
                && covers(grant.getResources(), rule.getResources())
                && covers(grant.getVerbs(), rule.getVerbs())
                && (empty(grant.getResourceNames()) || covers(grant.getResourceNames(), rule.getResourceNames()));
    }

    private static boolean covers(List<String> allowed, List<String> requested) {
        return allowed.contains("*") || (!empty(requested) && allowed.containsAll(requested));
    }

    private static boolean allows(List<String> allowed, String value) {
        return value != null && !empty(allowed) && (allowed.contains("*") || allowed.contains(value));
    }

    private void validateRules(List<ResourceRule> rules) throws Exception {
        if (empty(rules)) throw new BadRequestException("At least one publication rule is required");
        for (var rule : rules) {
            if (rule == null || !terms(rule.getApiGroups()) || !terms(rule.getResources()) || !terms(rule.getVerbs())
                    || (!empty(rule.getResourceNames()) && !terms(rule.getResourceNames()))) {
                throw new BadRequestException("Invalid publication rule");
            }
            for (var kind : rule.getResources()) {
                if (!"*".equals(kind) && !kind.equals(registry.getCanonicalKind(kind))) {
                    throw new BadRequestException("Publication rules require canonical kinds");
                }
            }
        }
    }

    private static void requireIdentity(Resource resource, String kind) throws BadRequestException {
        if (resource == null || !"iac.chthonios.org/v1".equals(resource.getApiVersion())
                || !kind.equals(resource.getKind()) || resource.getMetadata() == null
                || !label(resource.getMetadata().getName())
                || !label(Namespace.normalise(resource.getMetadata().getNamespace()))) {
            throw new BadRequestException("Invalid publication resource identity");
        }
    }

    private static boolean label(String value) {
        return value != null && LABEL.matcher(value).matches();
    }

    private static boolean terms(List<String> values) {
        return !empty(values) && values.stream().allMatch(value -> value != null && !value.isBlank());
    }

    private static boolean empty(List<?> values) {
        return values == null || values.isEmpty();
    }
}
