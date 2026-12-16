package org.chthonios.knative.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.util.Map;

/** Trusted deployment settings. No implicit destination when the map has a single entry. */
@ConfigurationProperties("chthonios.service.knative")
public record KnativeProperties(Map<String, Connection> connections) {
    public KnativeProperties {
        connections = connections == null ? Map.of() : Map.copyOf(connections);
    }

    public boolean isConfigured(String name) {
        return name != null && !name.isBlank() && connections.containsKey(name);
    }

    public record Connection(URI url, String authorization) {
        public Connection {
            if (url == null || url.getHost() == null || url.getRawUserInfo() != null || url.getRawFragment() != null
                    || !("https".equalsIgnoreCase(url.getScheme()) || "http".equalsIgnoreCase(url.getScheme()))
                    || url.getPort() == 0 || url.getPort() > 65535) {
                throw new IllegalArgumentException("Invalid Knative HTTP endpoint");
            }
            if (authorization != null && (authorization.isBlank() || !authorization.matches("[ -~]+"))) {
                throw new IllegalArgumentException("Invalid Knative authorization");
            }
        }

        @Override
        public String toString() {
            return "Connection[redacted]";
        }
    }
}
