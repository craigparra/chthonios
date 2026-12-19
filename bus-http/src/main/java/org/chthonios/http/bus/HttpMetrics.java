package org.chthonios.http.bus;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** The timer provides both request count and duration. */
@Component
public final class HttpMetrics {
    private final MeterRegistry registry;

    /** Creates the metrics in the application's registry. */
    public HttpMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** Records how long a request took and how it ended. */
    public void record(String adapter, String outcome, long nanos) {
        registry.timer("chthonios.http.requests", "adapter", adapter, "outcome", outcome)
                .record(nanos, TimeUnit.NANOSECONDS);
    }
}
