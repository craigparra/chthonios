package org.chthonios.mail.conf;

import org.chthonios.core.sdk.MailAddresses;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Publish local consumers only after the complete catalog has passed validation. */
@Component
public final class MailCatalog {
    private final Map<String, MailProperties> definitions;
    private final List<MailProperties> ordered;

    /** Creates the catalogue and checks every adapter. Refuses shared route IDs and addresses. */
    public MailCatalog(Environment environment, MailAddresses addresses) {
        var ids = new HashSet<String>();
        var consumers = new HashSet<String>();
        var snapshot = new TreeMap<String, MailProperties>();
        MailProperties.bind(environment).forEach((name, input) -> {
            var adapter = input.resolve(name, addresses);
            if (!ids.add(adapter.routeId())) throw new IllegalArgumentException("Duplicate mail route ID");
            if (!consumers.add(adapter.consumerUri().split("\\?", 2)[0])) {
                throw new IllegalArgumentException("Duplicate mail consumer address");
            }
            snapshot.put(name, adapter);
        });
        definitions = Map.copyOf(snapshot);
        ordered = List.copyOf(snapshot.values());
        addresses.validateLocalQueues(ordered.stream()
                .map(p -> new MailAddresses.Endpoint(p.name(), p.serviceName(), p.consumerUri())).toList());
    }

    /** Returns every adapter, by name. */
    public List<MailProperties> ordered() { return ordered; }

    /** Returns an adapter by name. Fails when it is unknown. */
    public MailProperties require(String name) {
        var adapter = definitions.get(name);
        if (adapter == null) throw new IllegalArgumentException("Unknown mail adapter");
        return adapter;
    }
}
