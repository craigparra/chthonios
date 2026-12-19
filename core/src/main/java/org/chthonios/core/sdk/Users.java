package org.chthonios.core.sdk;

import org.apache.camel.ProducerTemplate;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.user.DirectoryFacets;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.model.user.UserProfile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.USER_QUEUE;
import static org.chthonios.core.conf.Properties.USER_QUEUE_URI_SDK;

/**
 * Reads the caller's realm directory from api-user. Every call takes optional caller headers: a raw IAM token or
 * Bearer authorization, and a correlation ID. Refusals have a status and no body. One request per invocation.
 */
@Component
public final class Users {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            // A newer api-user may add fields during a rolling upgrade; this SDK reads the ones it knows.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final AbstractClient transport;

    Users(@Value(USER_QUEUE_URI_SDK) String configured, HttpAddresses addresses,
          Environment environment, ProducerTemplate producer) {
        int wait = environment.getProperty("chthonios.service.user.reply-timeout-ms", Integer.class, 30_000);
        if (wait < 1) throw new IllegalArgumentException("Invalid user reply timeout");
        String queue = addresses.httpMode() ? null : queueEndpoint(configured, addresses, wait);
        transport = new AbstractClient() {
            @Override protected String getRemoteUri() {
                return queue != null ? queue : httpEndpoint(
                        environment.resolveRequiredPlaceholders(USER_QUEUE_URI_SDK), addresses, wait);
            }
        };
        transport.setProducer(producer);
    }

    /** Searches people by text and exact facet values. Null page and size take the service defaults. */
    public RemoteExchange<DirectoryPage> search(String text, Map<String, String> facets, Integer page, Integer size,
                                                Map<String, String> headers) throws Exception {
        var request = JSON.createObjectNode();
        if (text != null) request.put("q", text);
        if (facets != null && !facets.isEmpty()) {
            var values = request.putObject("facets");
            facets.forEach(values::put);
        }
        if (page != null) request.put("page", page);
        if (size != null) request.put("size", size);
        return call("search", request, headers, DirectoryPage.class);
    }

    /** Returns the values that a directory search can filter by. */
    public RemoteExchange<DirectoryFacets> facets(Map<String, String> headers) throws Exception {
        return call("facets", JSON.createObjectNode(), headers, DirectoryFacets.class);
    }

    /** The organisation tree under root, or every tree when root is null. */
    public RemoteExchange<OrgNode> tree(String root, Map<String, String> headers) throws Exception {
        var request = JSON.createObjectNode();
        if (root != null) request.put("root", root);
        return call("tree", request, headers, OrgNode.class);
    }

    /** Returns one person's card. */
    public RemoteExchange<UserCard> card(String subject, Map<String, String> headers) throws Exception {
        return call("card", subject(subject), headers, UserCard.class);
    }

    /** Returns one person's profile. */
    public RemoteExchange<UserProfile> profile(String subject, Map<String, String> headers) throws Exception {
        return call("profile", subject(subject), headers, UserProfile.class);
    }

    /** The caller's own profile. */
    public RemoteExchange<UserProfile> me(Map<String, String> headers) throws Exception {
        return call("me", JSON.createObjectNode(), headers, UserProfile.class);
    }

    /** The caller's own links. A reply never carries external IDs. */
    public RemoteExchange<LinkView[]> links(Map<String, String> headers) throws Exception {
        return call("links", JSON.createObjectNode(), headers, LinkView[].class);
    }

    /** The caller's own notification preferences. The reply's {@code x-chth-user-version} is their version. */
    public RemoteExchange<UserPreferences> preferences(Map<String, String> headers) throws Exception {
        return call("preferences", JSON.createObjectNode(), headers, UserPreferences.class);
    }

    /**
     * Replaces the caller's preferences if {@code version} is the stored one (0 for none); a stale one gives 412.
     * The version in {@code preferences} is ignored.
     */
    public RemoteExchange<UserPreferences> savePreferences(long version, UserPreferences preferences,
                                                           Map<String, String> headers) throws Exception {
        if (version < 0 || preferences == null) throw new IllegalArgumentException("Invalid preferences");
        var request = JSON.createObjectNode();
        request.set("types", JSON.valueToTree(preferences.types()));
        return call("savePreferences", request, headers, UserPreferences.class, Long.toString(version));
    }

    /** Resets the caller's preferences to the defaults. The reply's {@code x-chth-user-version} is their new version. */
    public RemoteExchange<UserPreferences> resetPreferences(Map<String, String> headers) throws Exception {
        return call("resetPreferences", JSON.createObjectNode(), headers, UserPreferences.class);
    }

    /**
     * Links the subject to the external account at the instance, or re-verifies the subject's link there. Needs
     * {@code user:links:admin}. Another subject's verified or suspended link to the same account gives 409.
     */
    public RemoteExchange<LinkView> assertLink(String subject, String instance, String externalId,
                                               Map<String, String> headers) throws Exception {
        return call("assertLink", link(subject, instance).put("externalId", required(externalId, "external ID")),
                headers, LinkView.class);
    }

    /** Suspends the subject's link at the instance. Needs {@code user:links:admin}. */
    public RemoteExchange<LinkView> suspendLink(String subject, String instance, Map<String, String> headers)
            throws Exception {
        return call("suspendLink", link(subject, instance), headers, LinkView.class);
    }

    /** Revokes the subject's link at the instance, which frees its account. Needs {@code user:links:admin}. */
    public RemoteExchange<LinkView> revokeLink(String subject, String instance, Map<String, String> headers)
            throws Exception {
        return call("revokeLink", link(subject, instance), headers, LinkView.class);
    }

    /**
     * Gives the group a channel at the link instance: {@code target} is the provider's own identifier for it. Needs
     * {@code user:links:admin}. The group must be in the realm's directory, and the instance must offer an address
     * for the target (else 400). The reply never carries the target.
     */
    public RemoteExchange<LinkView> assertGroupLink(String group, String instance, String target,
                                                    Map<String, String> headers) throws Exception {
        return call("assertGroupLink", groupLink(group, instance).put("target", required(target, "channel target")),
                headers, LinkView.class);
    }

    /** Removes the group's channel at the instance. Needs {@code user:links:admin}; a missing one gives 404. */
    public RemoteExchange<LinkView> removeGroupLink(String group, String instance, Map<String, String> headers)
            throws Exception {
        return call("removeGroupLink", groupLink(group, instance), headers, LinkView.class);
    }

    /**
     * Resolves users and groups into addresses and preferences, within the caller's realm. Needs {@code user:resolve},
     * which only a client credential may use (else 403). The request may be up to 256 KiB and name as many users and
     * groups as the service's recipient limit allows (else 400). The reply carries addresses: never log it.
     */
    public RemoteExchange<ResolveReply> resolve(ResolveRequest request, Map<String, String> headers) throws Exception {
        if (request == null) throw new IllegalArgumentException("Invalid resolve request");
        ObjectNode body = JSON.valueToTree(request);
        if (request.type() == null) body.remove("type");
        return call("resolve", body, headers, ResolveReply.class);
    }

    private static ObjectNode groupLink(String group, String instance) {
        return JSON.createObjectNode().put("group", required(group, "group")).put("instance",
                required(instance, "link instance"));
    }

    private static ObjectNode link(String subject, String instance) {
        return subject(subject).put("instance", required(instance, "link instance"));
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Invalid " + name);
        return value;
    }

    private static ObjectNode subject(String subject) {
        if (subject == null || subject.isBlank()) throw new IllegalArgumentException("Invalid user subject");
        return JSON.createObjectNode().put("subject", subject);
    }

    private <T> RemoteExchange<T> call(String operation, ObjectNode request, Map<String, String> headers,
                                       Class<T> type) throws Exception {
        return call(operation, request, headers, type, null);
    }

    private <T> RemoteExchange<T> call(String operation, ObjectNode request, Map<String, String> headers,
                                       Class<T> type, String version) throws Exception {
        var outbound = outboundHeaders(operation, headers);
        if (version != null) outbound.put(USER_VERSION, version);
        var result = new RemoteExchange<T>();
        String reply;
        try {
            reply = transport.requestRaw(transport.getRemoteUri(), outbound, JSON.writeValueAsString(request), response ->
                    response.forEach((key, value) -> {
                        if (USER_STATUS.equalsIgnoreCase(key)) result.setHeader(USER_STATUS, String.valueOf(value));
                        if (CORRELATION_ID.equalsIgnoreCase(key)) result.setHeader(CORRELATION_ID, String.valueOf(value));
                        if (USER_VERSION.equalsIgnoreCase(key)) result.setHeader(USER_VERSION, String.valueOf(value));
                    }));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedException("User request interrupted");
        } catch (Exception ignored) {
            throw new IOException("User exchange failed");
        }
        String status = result.getHeader(USER_STATUS);
        if (status == null || !status.matches("200|[45][0-9]{2}")
                || !outbound.get(CORRELATION_ID).equals(result.getHeader(CORRELATION_ID))) {
            throw new IllegalStateException("Invalid user reply headers");
        }
        if ("200".equals(status)) {
            try {
                var body = reply == null ? null : JSON.readValue(reply, type);
                if (body == null) throw new IllegalStateException("Invalid user reply");
                result.setBody(body);
            } catch (JacksonException | NullPointerException invalid) {
                throw new IllegalStateException("Invalid user reply");
            }
        }
        return result;
    }

    private static Map<String, String> outboundHeaders(String operation, Map<String, String> headers) {
        var outbound = new HashMap<String, String>();
        outbound.put(USER_OPERATION, operation);
        if (headers != null) headers.forEach((key, value) -> {
            String name;
            if ("Authorization".equalsIgnoreCase(key)) {
                if (value == null || !value.regionMatches(true, 0, "Bearer ", 0, 7))
                    throw new IllegalArgumentException("Expected bearer credential");
                name = IAM_TOKEN;
                value = value.substring(7);
            } else if (IAM_TOKEN.equalsIgnoreCase(key)) name = IAM_TOKEN;
            else if (CORRELATION_ID.equalsIgnoreCase(key)) name = CORRELATION_ID;
            else return;
            if (value == null || value.isBlank() || value.chars().anyMatch(Character::isISOControl)
                    || outbound.putIfAbsent(name, value) != null) throw new IllegalArgumentException("Invalid user header");
        });
        outbound.computeIfAbsent(CORRELATION_ID, ignored -> ThreadLocalState.hasCorrelationId()
                ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString());
        String correlation = outbound.get(CORRELATION_ID);
        if (correlation.isBlank() || correlation.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid user correlation");
        return outbound;
    }

    private static String httpEndpoint(String configured, HttpAddresses addresses, int wait) {
        var target = URI.create(HttpAddresses.base(configured));
        if (!target.getPath().endsWith("/user/exchange/user") || !target.normalize().equals(target)
                || target.getPort() == 0) throw new IllegalArgumentException("Invalid user target");
        var options = HttpAddresses.options(addresses.http(configured));
        if (!options.containsKey("httpClient.responseTimeout")
                && !HttpAddresses.options(configured).containsKey("responseTimeout")) {
            options.put("responseTimeout", Integer.toString(wait));
        }
        options.put("httpClientConfigurer", "#bean:userClusterPassphrases");
        return HttpAddresses.endpoint(target.toString(), options);
    }

    private static String queueEndpoint(String configured, HttpAddresses addresses, int wait) {
        String prefix = configured.startsWith(HttpAddresses.DIRECT) ? HttpAddresses.DIRECT : addresses.queuePrefix();
        String uri = configured.isEmpty() ? prefix + USER_QUEUE : configured;
        String queue = HttpAddresses.queue(uri, prefix);
        var options = HttpAddresses.options(uri);
        String reply = addresses.replyInstance() == null ? null : "PRIVILEGED.QUEUE.SERVICE.USER.REP.V1";
        addresses.configureReply(options, reply, prefix);
        if (HttpAddresses.JMS.equals(prefix)) {
            options.putIfAbsent("requestTimeout", Integer.toString(wait));
        }
        return addresses.registerServiceQueue(USER_QUEUE, HttpAddresses.endpoint(queue, options));
    }
}
