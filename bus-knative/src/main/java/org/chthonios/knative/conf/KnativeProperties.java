package org.chthonios.knative.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** Trusted deployment settings. No implicit destination when the map has a single entry. */
@ConfigurationProperties("chthonios.service.knative")
public record KnativeProperties(Map<String, Connection> connections, @DefaultValue Receiver receiver) {
    public static final String RECEIVER = "chthonios.service.knative.receiver";
    public static final String DEFAULT_PATH = "/knative/events";
    public static final String LOCAL_TOPIC = "seda:PRIVILEGED.TOPIC.KNATIVE.V1?multipleConsumers=true&discardIfNoConsumers=true";
    public static final String SHARED_TOPIC = "jms:topic:PRIVILEGED.TOPIC.KNATIVE.V1";

    public KnativeProperties(Map<String, Connection> connections) {
        this(connections, new Receiver(false, DEFAULT_PATH, 1048576, LOCAL_TOPIC, List.of()));
    }

    @ConstructorBinding
    public KnativeProperties {
        connections = connections == null ? Map.of() : Map.copyOf(connections);
    }

    public boolean isConfigured(String name) {
        return name != null && !name.isBlank() && connections.containsKey(name);
    }

    public record Receiver(boolean enabled, @DefaultValue(DEFAULT_PATH) String path,
                           @DefaultValue("1048576") int maxBytes, @DefaultValue(LOCAL_TOPIC) String topic,
                           List<Grant> grants) {
        public Receiver {
            grants = grants == null ? List.of() : List.copyOf(grants);
            if (!path.matches("(/[a-zA-Z0-9_-][a-zA-Z0-9._-]*)+") || maxBytes < 1 || maxBytes == Integer.MAX_VALUE
                    || !(LOCAL_TOPIC.equals(topic) || SHARED_TOPIC.equals(topic))) {
                throw new IllegalArgumentException("Invalid Knative receiver settings");
            }
        }
    }

    /** Exact source and full HTTP Authorization value supplied by deployment. */
    public record Grant(String source, String authorization) {
        public Grant {
            if (source == null || source.isBlank() || authorization == null || authorization.isBlank()
                    || !authorization.matches("[ -~]+")) {
                throw new IllegalArgumentException("Invalid Knative receiver grant");
            }
        }

        @Override
        public String toString() {
            return "Grant[redacted]";
        }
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
