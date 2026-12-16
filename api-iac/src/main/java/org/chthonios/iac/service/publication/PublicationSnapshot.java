package org.chthonios.iac.service.publication;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/** Compiles grants into immutable values. Never retain mutable resources or consult storage while matching. */
final class PublicationSnapshot {
    private static final Logger log = LoggerFactory.getLogger(PublicationSnapshot.class);
    // Neither field is a legal identifier. Explicit resolution only consults stored destinations.
    private static final DestinationRef AUTOMATIC = new DestinationRef("", "");

    private record Key(String namespace, String group, String kind, String verb) {}
    private record Grant(Set<String> names, Map<DestinationRef, String> targets) {}

    private final Map<DestinationRef, String> destinations;
    private final Map<Key, List<Grant>> index;
    private final Map<DestinationRef, String> automatic;

    PublicationSnapshot(List<Resource> resources, PublicationRules rules, PublicationSettings settings,
                        PublicationDirectory.Connections connections) throws Exception {
        var policies = new HashMap<String, ResourcePublicationPolicy>();
        var bindings = new ArrayList<ResourcePublicationPolicyBinding>();
        var resolved = new HashMap<DestinationRef, String>();
        boolean valid = true;
        for (Resource resource : resources) {
            try {
                switch (resource) {
                    case CloudEventDestination target -> {
                        rules.validate(target);
                        var metadata = target.getMetadata();
                        var ref = new DestinationRef(Namespace.normalise(metadata.getNamespace()), metadata.getName());
                        String connection = target.getSpec().getConnectionRef();
                        if (connections.isConfigured(connection)) resolved.put(ref, connection);
                        else valid = false;
                    }
                    case ResourcePublicationPolicy policy -> {
                        rules.validate(policy);
                        policies.put(policy.getMetadata().getName(), policy);
                    }
                    case ResourcePublicationPolicyBinding binding -> bindings.add(binding);
                    default -> throw new IllegalStateException("Unexpected publication configuration kind");
                }
            } catch (BadRequestException invalid) {
                valid = false;
                log.warn("Ignoring malformed publication configuration");
            }
        }
        destinations = Map.copyOf(resolved);
        String fallback = settings.getDefaultConnection();
        automatic = valid && policies.isEmpty() && bindings.isEmpty() && settings.getMode() == PublicationSettings.Mode.AUTO
                && fallback != null && !fallback.isBlank() && connections.isConfigured(fallback)
                ? Map.of(AUTOMATIC, fallback) : Map.of();

        var grants = new HashMap<Key, List<Grant>>();
        for (var binding : bindings) {
            try {
                var policy = policies.get(rules.policyName(binding));
                if (policy == null) throw new BadRequestException("Missing publication policy");
                rules.validate(policy, binding);
                var targets = new HashMap<DestinationRef, String>();
                for (var ref : policy.getSpec().getDestinations()) {
                    var connection = destinations.get(ref);
                    if (connection == null) throw new BadRequestException("Unresolved publication destination");
                    targets.put(ref, connection);
                }
                index(grants, binding, Map.copyOf(targets));
            } catch (BadRequestException invalid) {
                // Validation diagnostics are fixed messages, never the submitted rules or transport details.
                log.warn("Ignoring publication binding: {}", invalid.getMessage());
            }
        }
        grants.replaceAll((key, entries) -> List.copyOf(entries));
        index = Map.copyOf(grants);
    }

    private static void index(Map<Key, List<Grant>> grants, ResourcePublicationPolicyBinding binding,
                              Map<DestinationRef, String> targets) {
        String namespace = Namespace.normalise(binding.getMetadata().getNamespace());
        for (var rule : binding.getSpec().getRules()) {
            var names = rule.getResourceNames();
            var grant = new Grant(names == null ? Set.of() : Set.copyOf(names), targets);
            for (String group : rule.getApiGroups()) {
                for (String kind : rule.getResources()) {
                    for (String verb : rule.getVerbs()) {
                        var key = new Key(namespace, group, kind, verb);
                        grants.computeIfAbsent(key, ignored -> new ArrayList<>()).add(grant);
                    }
                }
            }
        }
    }

    String resolve(DestinationRef ref) {
        return destinations.get(ref);
    }

    Map<DestinationRef, String> select(Resource resource, String verb) {
        if (resource == null || resource.getMetadata() == null || resource.getMetadata().getName() == null
                || resource.getKind() == null || resource.getKind().isBlank()
                || verb == null || verb.isBlank() || resource.getApiVersion() == null) return Map.of();
        String api = resource.getApiVersion();
        int slash = api.indexOf('/');
        if (slash <= 0 || slash != api.lastIndexOf('/') || slash == api.length() - 1) return Map.of();
        if (index.isEmpty()) return automatic;

        var metadata = resource.getMetadata();
        String namespace = Namespace.normalise(metadata.getNamespace());
        var result = new HashMap<DestinationRef, String>();
        // The native event contains the canonical stored kind. Only the binding may use wildcards.
        for (String group : List.of(api.substring(0, slash), "*")) {
            for (String kind : List.of(resource.getKind(), "*")) {
                for (String action : List.of(verb, "*")) {
                    for (var grant : index.getOrDefault(new Key(namespace, group, kind, action), List.of())) {
                        if (grant.names.isEmpty() || grant.names.contains("*") || grant.names.contains(metadata.getName())) {
                            result.putAll(grant.targets);
                        }
                    }
                }
            }
        }
        return Map.copyOf(result);
    }
}
