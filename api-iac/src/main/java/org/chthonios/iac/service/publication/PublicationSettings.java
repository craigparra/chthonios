package org.chthonios.iac.service.publication;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Native forwarding and explicit calls have independent deployment defaults. */
@Component
@ConfigurationProperties("chthonios.service.iac.publication")
public class PublicationSettings {
    /** How resource events are published automatically, or whether publication is off. */
    public enum Mode { AUTO, RESTRICTED, DISABLED }

    private Mode mode = Mode.AUTO;
    private String defaultConnection;
    private String defaultDestination;
    private Duration refreshInterval = Duration.ofSeconds(30);
    private Duration maxAge = Duration.ofSeconds(60);

    public Mode getMode() { return mode; }
    public void setMode(Mode mode) { this.mode = mode; }
    public String getDefaultConnection() { return defaultConnection; }
    public void setDefaultConnection(String connection) { defaultConnection = connection; }
    public String getDefaultDestination() { return defaultDestination; }
    public void setDefaultDestination(String destination) { defaultDestination = destination; }
    public Duration getRefreshInterval() { return refreshInterval; }
    /** Sets how often the publication directory refreshes. Must be at least one millisecond. */
    public void setRefreshInterval(Duration interval) {
        if (interval.toMillis() < 1) throw new IllegalArgumentException("Refresh interval must be at least one millisecond");
        refreshInterval = interval;
    }

    public Duration getMaxAge() { return maxAge; }
    /** Sets how old a snapshot may be before it is refused. Must be positive. */
    public void setMaxAge(Duration age) {
        if (age.toNanos() < 1) throw new IllegalArgumentException("Maximum snapshot age must be positive");
        maxAge = age;
    }
}
