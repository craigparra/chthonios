package org.chthonios.http.bus;

import org.chthonios.http.conf.AdapterCatalog;
import org.chthonios.http.conf.AdapterDefinition;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;

/** Dispatch only to declared local consumers. Once there, the address owns selection. */
@Component
public final class HttpDispatch {
    private final AdapterCatalog catalog;

    /** Creates the dispatcher over the configured adapters. */
    public HttpDispatch(AdapterCatalog catalog) {
        this.catalog = catalog;
    }

    /** Returns the address of an adapter's operation. Refuses unknown names. */
    public String resolve(String name, String operation) {
        if (name == null) throw invalid();
        var endpoints = catalog.require(name).endpoints();
        if (HTTP_OPERATION_BASIC_REQUEST.equals(operation)) return endpoints.single();
        if (HTTP_OPERATION_PARALLEL_REQUEST.equals(operation)) return endpoints.batch();
        throw invalid();
    }

    /** Requires the headers to name this adapter and operation, each once. */
    static void validate(Map<String, Object> headers, AdapterDefinition adapter, boolean batch) {
        boolean named = false;
        boolean selected = false;
        String operation = batch ? HTTP_OPERATION_PARALLEL_REQUEST : HTTP_OPERATION_BASIC_REQUEST;
        for (var entry : headers.entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if (key.equals(HTTP_ADAPTER)) {
                if (named || !adapter.name().equals(entry.getValue())) throw invalid();
                named = true;
            }
            if (key.startsWith("x-chth-") && key.endsWith("-operation")) {
                if (selected || !adapter.endpoints().operationHeader().equalsIgnoreCase(key)
                        || !operation.equals(entry.getValue())) throw invalid();
                selected = true;
            }
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid HTTP adapter selection");
    }
}
