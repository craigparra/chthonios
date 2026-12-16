package org.chthonios.http.bus;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** The timer provides both request count and duration. */
@Component
public final class HttpMetrics {
    private final MeterRegistry registry;

    public HttpMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    public void record(String adapter, String outcome, long nanos) {
        registry.timer("chthonios.http.requests", "adapter", adapter, "outcome", outcome)
                .record(nanos, TimeUnit.NANOSECONDS);
    }
}
