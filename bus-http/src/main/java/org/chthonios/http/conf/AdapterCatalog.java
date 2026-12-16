package org.chthonios.http.conf;

import org.chthonios.core.sdk.HttpAddresses;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Validate every declaration and local consumer before making any available to Camel. */
@Component
public final class AdapterCatalog {
    private final Map<String, AdapterDefinition> definitions;
    private final List<AdapterDefinition> ordered;

    public AdapterCatalog(Environment environment, HttpAddresses addresses) {
        var ids = new HashSet<String>();
        var consumers = new HashSet<String>();
        var snapshot = new TreeMap<String, AdapterDefinition>();
        HttpProperties.bind(environment).forEach((name, input) -> {
            var endpoints = addresses.server(name, input.serviceName(), input.consumerUri(), input.batchConsumerUri());
            var definition = new AdapterDefinition(input, endpoints);
            if (!ids.add(definition.routeId())) throw new IllegalArgumentException("Duplicate HTTP route ID");
            for (String uri : List.of(endpoints.single(), endpoints.batch(), definition.internalUri())) {
                if (!consumers.add(uri.split("\\?", 2)[0])) {
                    throw new IllegalArgumentException("Duplicate HTTP consumer address");
                }
            }
            snapshot.put(name, definition);
        });
        definitions = Map.copyOf(snapshot);
        ordered = List.copyOf(snapshot.values());
        addresses.validateLocalQueues(ordered.stream().map(AdapterDefinition::endpoints).toList());
    }

    public List<AdapterDefinition> all() { return ordered; }

    public AdapterDefinition require(String name) {
        var definition = definitions.get(name);
        if (definition == null) throw new IllegalArgumentException("Unknown HTTP adapter");
        return definition;
    }
}
