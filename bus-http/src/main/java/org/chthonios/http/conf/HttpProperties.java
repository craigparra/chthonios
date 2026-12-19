package org.chthonios.http.conf;

import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.core.env.Environment;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Transient binding input. Keep credentials out of diagnostics, even for failed conversions. */
record HttpProperties(String baseUrl, String basePath, String serviceName, String routeId,
                      String consumerUri, String batchConsumerUri, Map<String, String> headers,
                      List<PathOverride> overrides, Map<String, String> authentication,
                      @DefaultValue("100") int maxBatchSize, @DefaultValue("8") int maxConcurrency,
                      @DefaultValue("1048576") int maxBodyBytes, @DefaultValue("8388608") int maxMessageBytes,
                      @DefaultValue("5s") Duration capacityTimeout, @DefaultValue("2s") Duration connectTimeout,
                      @DefaultValue("10s") Duration responseTimeout) {

    /** Settings for one exact path. */
    record PathOverride(String path, String basePath, Map<String, String> headers, boolean clearHeaders) {
        @Override public String toString() { return "PathOverride[redacted]"; }
    }

    /** Reads the configured adapters. Refuses unknown settings without revealing values. */
    static Map<String, HttpProperties> bind(Environment environment) {
        try {
            return Binder.get(environment).bind("chthonios.adapter.http.adapters",
                    Bindable.mapOf(String.class, HttpProperties.class),
                    new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).orElse(Map.of());
        } catch (RuntimeException ignored) {
            throw new IllegalArgumentException("Cannot bind HTTP adapter declarations");
        }
    }

    @Override public String toString() { return "HttpProperties[redacted]"; }
}
