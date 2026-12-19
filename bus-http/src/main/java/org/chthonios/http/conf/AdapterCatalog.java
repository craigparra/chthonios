package org.chthonios.http.conf;

import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.http.auth.AuthenticationFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Validate every declaration and local consumer before making any available to Camel. */
@Component
public final class AdapterCatalog {
    private final Map<String, AdapterDefinition> definitions;
    private final List<AdapterDefinition> ordered;

    /** Creates the catalogue with only the built-in authentication. */
    public AdapterCatalog(Environment environment, HttpAddresses addresses) {
        this(environment, addresses, List.of());
    }

    /** Creates the catalogue with the installed kinds of authentication. */
    @Autowired
    public AdapterCatalog(Environment environment, HttpAddresses addresses,
                          ObjectProvider<AuthenticationFactory> factories) {
        this(environment, addresses, factories.orderedStream().toList());
    }

    /** Creates the catalogue with the given kinds of authentication. Refuses repeated types. */
    public AdapterCatalog(Environment environment, HttpAddresses addresses,
                          List<? extends AuthenticationFactory> factories) {
        var types = new HashMap<String, AuthenticationFactory>();
        for (var factory : factories) {
            String type = factory.type();
            if (type == null || type.isBlank() || types.putIfAbsent(type, factory) != null) {
                throw new IllegalArgumentException("Invalid or duplicate HTTP authentication type");
            }
        }
        var ids = new HashSet<String>();
        var consumers = new HashSet<String>();
        var snapshot = new TreeMap<String, AdapterDefinition>();
        HttpProperties.bind(environment).forEach((name, input) -> {
            var endpoints = addresses.server(name, input.serviceName(), input.consumerUri(), input.batchConsumerUri());
            var definition = new AdapterDefinition(input, endpoints, types);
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

    /** Returns every adapter, in order. */
    public List<AdapterDefinition> all() { return ordered; }

    /** Returns an adapter by name. Fails when it is unknown. */
    public AdapterDefinition require(String name) {
        var definition = definitions.get(name);
        if (definition == null) throw new IllegalArgumentException("Unknown HTTP adapter");
        return definition;
    }
}
