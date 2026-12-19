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

    private enum Dimension { GROUP, KIND, VERB }
    private record Key(String namespace, Dimension dimension, String term) {}
    private record Candidates(Set<Integer> exact, Set<Integer> wildcard) {
        /** Returns whether a rule can match, by exact value or by wildcard. */
        boolean contains(int id) { return exact.contains(id) || wildcard.contains(id); }
        /** Returns the number of candidate rules. */
        int size() { return exact.size() + wildcard.size(); }
    }
    private record Grant(Set<String> names, Map<DestinationRef, String> targets) {}

    private final Map<DestinationRef, String> destinations;
    private final Map<Key, Set<Integer>> index;
    private final List<Grant> grants;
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

        var ids = new HashMap<Key, Set<Integer>>();
        var entries = new ArrayList<Grant>();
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
                String namespace = Namespace.normalise(binding.getMetadata().getNamespace());
                var resolvedTargets = Map.copyOf(targets);
                for (var rule : binding.getSpec().getRules()) {
                    int id = entries.size();
                    entries.add(new Grant(terms(rule.getResourceNames()), resolvedTargets));
                    index(ids, namespace, Dimension.GROUP, rule.getApiGroups(), id);
                    index(ids, namespace, Dimension.KIND, rule.getResources(), id);
                    index(ids, namespace, Dimension.VERB, rule.getVerbs(), id);
                }
            } catch (BadRequestException invalid) {
                // Validation diagnostics are fixed messages, never the submitted rules or transport details.
                log.warn("Ignoring publication binding: {}", invalid.getMessage());
            }
        }
        ids.replaceAll((key, values) -> Set.copyOf(values));
        index = Map.copyOf(ids);
        grants = List.copyOf(entries);
    }

    private static Set<String> terms(List<String> values) {
        if (values == null || values.isEmpty() || values.contains("*")) return Set.of("*");
        return Set.copyOf(values);
    }

    // Store each rule ID once per distinct term, never once per combination of terms.
    private static void index(Map<Key, Set<Integer>> ids, String namespace, Dimension dimension,
                              List<String> values, int id) {
        for (String term : terms(values)) {
            var key = new Key(namespace, dimension, term);
            ids.computeIfAbsent(key, ignored -> new HashSet<>()).add(id);
        }
    }

    private Candidates candidates(String namespace, Dimension dimension, String value) {
        return new Candidates(index.getOrDefault(new Key(namespace, dimension, value), Set.of()),
                index.getOrDefault(new Key(namespace, dimension, "*"), Set.of()));
    }

    /** Returns the connection for a destination, or null when there is none. */
    String resolve(DestinationRef ref) {
        return destinations.get(ref);
    }

    /** Returns the destinations and connections selected for a verb on a resource. */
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
        // Probe from the smallest dimension, intersecting IDs so every term belongs to one rule.
        var groups = candidates(namespace, Dimension.GROUP, api.substring(0, slash));
        var kinds = candidates(namespace, Dimension.KIND, resource.getKind());
        var verbs = candidates(namespace, Dimension.VERB, verb);
        var smallest = groups.size() < kinds.size() ? groups : kinds;
        if (verbs.size() < smallest.size()) smallest = verbs;
        for (var ids : List.of(smallest.exact, smallest.wildcard)) {
            for (int id : ids) {
                if (!groups.contains(id) || !kinds.contains(id) || !verbs.contains(id)) continue;
                var grant = grants.get(id);
                if (grant.names.contains("*") || grant.names.contains(metadata.getName())) {
                    result.putAll(grant.targets);
                }
            }
        }
        return Map.copyOf(result);
    }
}
