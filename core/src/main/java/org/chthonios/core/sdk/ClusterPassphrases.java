package org.chthonios.core.sdk;

import org.apache.camel.component.http.HttpClientConfigurer;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.http.ProtocolException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.chthonios.core.bus.Headers.CLUSTER_PASSPHRASE;
import static org.chthonios.core.conf.Properties.*;

/**
 * Authenticates peers for cluster HTTP request/reply. The ordered {@code chthonios.cluster.passphrase}
 * setting is read at construction. Senders use the first key and receivers accept any configured key,
 * allowing old and new replicas to overlap during rotation.
 *
 * @since 1.0.0
 */
@Component("clusterPassphrases")
public class ClusterPassphrases implements HttpClientConfigurer {

    private final Environment environment;
    private final List<String> keys;
    private final Set<URI> adapterTargets;

    /**
     * Loads the ordered cluster key list, stripping surrounding whitespace and discarding blank
     * entries.
     *
     * @param environment Spring environment supplying the scalar or indexed passphrase setting
     * @throws IllegalArgumentException if a key contains a comma or a character outside printable ASCII
     */
    public ClusterPassphrases(Environment environment) {
        this(environment, HttpAddresses.httpMode(environment) ? new HttpAddresses(environment) : null);
    }

    private ClusterPassphrases(Environment environment, HttpAddresses addresses) {
        this(environment, addresses, addresses == null ? null : new MailAddresses(environment, addresses));
    }

    @Autowired
    ClusterPassphrases(Environment environment, HttpAddresses addresses, MailAddresses mail) {
        this.environment = environment;
        adapterTargets = addresses == null ? Set.of()
                : Stream.concat(addresses.clusterTargets().stream(), mail.clusterTargets().stream())
                .collect(Collectors.toUnmodifiableSet());
        keys = Binder.get(environment).bind("chthonios.cluster.passphrase", Bindable.listOf(String.class))
                .orElse(List.of()).stream().map(String::strip).filter(key -> !key.isEmpty()).toList();
        for (String key : keys) {
            if (!key.chars().allMatch(c -> c >= 32 && c <= 126 && c != ',')) {
                throw new IllegalArgumentException("Cluster passphrases must be printable ASCII without commas.");
            }
        }
    }

    /** Inbox delivery is a single attempt, including when the peer response is lost. */
    @Bean
    public HttpClientConfigurer inboxClusterPassphrases() {
        return mailClusterPassphrases();
    }

    /** A directory read is a single attempt. The caller decides whether to ask again. */
    @Bean
    public HttpClientConfigurer userClusterPassphrases() {
        return mailClusterPassphrases();
    }

    /** A notification is a single attempt: a lost reply can mean it was already sent. */
    @Bean
    public HttpClientConfigurer notifyClusterPassphrases() {
        return mailClusterPassphrases();
    }

    /** Both mail and gateway requests may already have delivered when a peer returns a retryable status. */
    @Bean
    public HttpClientConfigurer messageClusterPassphrases() {
        return mailClusterPassphrases();
    }

    /** Adds the cluster passphrase to adapter requests and turns off automatic retries. */
    @Bean({"mailClusterPassphrases", "httpAdapterClusterPassphrases"})
    public HttpClientConfigurer mailClusterPassphrases() {
        return builder -> {
            configureHttpClient(builder);
            builder.disableAutomaticRetries();
        };
    }

    /**
     * Checks a presented HTTP credential against every configured cluster key. Missing credentials and
     * an empty key list deny access.
     *
     * @param supplied passphrase presented by the peer
     * @return true if a configured key matches
     */
    public boolean accepts(String supplied) {
        if (supplied == null || supplied.isBlank()) {
            return false;
        }
        byte[] candidate = supplied.getBytes(StandardCharsets.UTF_8);
        boolean matched = false;
        for (String key : keys) {
            matched |= MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), candidate);
        }
        return matched;
    }

    /**
     * Selects the cluster HTTP client configurer for an eligible SDK destination that has no explicit
     * configurer.
     *
     * @param uri Camel producer endpoint URI
     * @return the endpoint URI to use for the outbound call
     */
    String outboundEndpoint(String uri) {
        if ((!uri.startsWith("http://") && !uri.startsWith("https://")) || uri.contains("httpClientConfigurer=")
                || !configuredTargets().contains(endpointAddress(uri))) {
            return uri;
        }
        return uri + (uri.contains("?") ? "&" : "?") + "httpClientConfigurer=#bean:clusterPassphrases";
    }

    /**
     * Extracts the destination address preceding the Camel endpoint query options.
     *
     * @param uri configured endpoint URI
     * @return the address used for destination matching
     * @throws IllegalArgumentException if the address is not a valid URI
     */
    private static URI endpointAddress(String uri) {
        int query = uri.indexOf('?');
        return URI.create(query < 0 ? uri : uri.substring(0, query));
    }

    /**
     * Resolves HTTP and HTTPS destinations from the configured SDK and route-forwarding endpoints.
     *
     * @return the set of destination addresses with Camel query options removed
     */
    private Set<URI> configuredTargets() {
        var services = Stream.of(CACHE_QUEUE_URI_SDK, CACHE_QUEUE_URI_FWD_VERSIONS_SIZE,
                        CACHE_QUEUE_URI_FWD_VERSIONS_LIST, CACHE_QUEUE_URI_FWD_VERSIONS_CLEAR,
                        CACHE_QUEUE_URI_FWD_VERSIONS_PUSH, CLI_QUEUE_URI_SDK, DATASTORE_QUEUE_URI_SDK,
                        ENCRYPTION_QUEUE_URI_SDK, HEALTH_QUEUE_URI_SDK, IAC_QUEUE_URI_SDK,
                        IAC_QUEUE_URI_PRIVILEGED_SDK, IAC_QUEUE_URI_PRIVILEGED_FWD, IAC_QUEUE_URI_PRIVILEGED_FWD_IAC,
                        IAM_QUEUE_URI_REALMS_SDK, INBOX_QUEUE_URI_SDK, JWT_QUEUE_URI_SDK, LDAP_QUEUE_URI_SDK,
                        MESSAGE_QUEUE_URI_SDK, NOTIFY_QUEUE_URI_SDK, USER_QUEUE_URI_SDK, VERSIONS_QUEUE_URI_SDK)
                .map(environment::resolveRequiredPlaceholders)
                .filter(uri -> uri.startsWith("http://") || uri.startsWith("https://"))
                .map(ClusterPassphrases::endpointAddress);
        return Stream.concat(services, adapterTargets.stream())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Disables redirects and installs a request interceptor for cluster POSTs. The interceptor removes
     * any caller-supplied cluster credential and adds the active key only for an exact configured
     * destination.
     *
     * @param builder Apache HTTP client builder for this Camel endpoint
     */
    @Override
    public void configureHttpClient(HttpClientBuilder builder) {
        // Endpoint URIs can name this bean. Authenticate only the actual configured HTTP destinations.
        Set<URI> targets = configuredTargets();
        builder.disableRedirectHandling().addRequestInterceptorLast((request, entity, context) -> {
            request.removeHeaders(CLUSTER_PASSPHRASE);
            try {
                if ("POST".equals(request.getMethod()) && targets.contains(request.getUri()) && !keys.isEmpty()) {
                    request.setHeader(CLUSTER_PASSPHRASE, keys.getFirst());
                }
            } catch (URISyntaxException malformedTarget) {
                throw new ProtocolException("Invalid cluster request target", malformedTarget);
            }
        });
    }
}
