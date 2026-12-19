package org.chthonios.user.link.teams;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One Teams link instance. The external ID is the person's Entra object ID ({@code oid}) in lower case. People link
 * the {@code oid} that IAM recorded when they signed in through the configured Entra provider and tenant; nothing is
 * ever derived from an email address. No message here carries an {@code oid}, a token or a reply, and nothing is
 * logged.
 */
record TeamsLinkProvider(String name, Iam iam, String audience, String basic, String iamProvider, String tenant,
                         HttpAdapter graph, String messageProvider) implements LinkProvider {
    static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final String SCOPE = "iam:identities";
    /** The only Graph user fields read, which are also the summary's keys. */
    private static final List<String> SUMMARY = List.of("displayName", "userPrincipalName");

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN, LinkMethod.ATTRIBUTE); }

    @Override public String canonical(String externalId) {
        if (externalId == null || !GUID.matcher(externalId).matches()) {
            throw new IllegalArgumentException("Invalid Entra object ID");
        }
        return externalId.toLowerCase(Locale.ROOT);
    }

    /**
     * The {@code oid} of the subject's sign-in through the configured IAM provider and tenant. Empty when there is
     * none, and when there are several, because then none of them is known to be the person's account.
     */
    @Override public Optional<String> attribute(String realm, String subject) throws LinkUnavailableException {
        var token = iam(realm, "token", basic,
                Map.of("grant_type", "client_credentials", "resource", audience, "scope", SCOPE));
        var type = text(token, "token_type");
        var access = text(token, "access_token");
        if (!"Bearer".equalsIgnoreCase(type) || access == null) {
            throw new LinkUnavailableException("IAM gave no usable token for identities");
        }
        var identities = iam(realm, "identities", Iam.bearer(access), Map.of("subject", subject));
        if (!identities.isArray()) throw new LinkUnavailableException("IAM answered unusably");
        var vouched = new HashSet<String>();
        for (var identity : identities) {
            if (!iamProvider.equals(text(identity, "provider"))
                    || !tenant.equalsIgnoreCase(text(identity, "tenant"))) continue;
            var oid = text(identity, "oid");
            if (oid == null || !GUID.matcher(oid).matches()) throw new LinkUnavailableException("IAM answered unusably");
            vouched.add(canonical(oid));
        }
        return vouched.size() == 1 ? Optional.of(vouched.iterator().next()) : Optional.empty();
    }

    @Override public Optional<DeliveryAddress> address(String externalId) {
        if (externalId == null || !GUID.matcher(externalId).matches()) return Optional.empty();
        return Optional.of(new DeliveryAddress("im", messageProvider, "user:" + canonical(externalId)));
    }

    @Override public JsonNode summary(String externalId) throws LinkUnavailableException {
        if (externalId == null || !GUID.matcher(externalId).matches()) {
            throw new LinkUnavailableException("Unknown Entra account");
        }
        var reply = graph(new HttpRequestContext(Map.of("Accept", "application/json"),
                Map.of("$select", String.join(",", SUMMARY)), "GET", "/users/" + canonical(externalId), null));
        if (reply.status() == 404) throw new LinkUnavailableException("Unknown Entra account");
        var user = reply.body();
        if (reply.status() / 100 != 2 || user == null || !user.isObject()) {
            throw new LinkUnavailableException("Microsoft Graph answered unusably");
        }
        var summary = JsonNodeFactory.instance.objectNode();
        for (var field : SUMMARY) summary.put(field, text(user, field));
        return summary;
    }

    private JsonNode iam(String realm, String operation, String authorization, Map<String, ?> parameters)
            throws LinkUnavailableException {
        Iam.Reply reply;
        try {
            reply = iam.call(realm, operation, authorization, parameters);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LinkUnavailableException("IAM request interrupted");
        } catch (Exception failed) {
            throw new LinkUnavailableException("IAM could not be reached");
        }
        if (reply == null || reply.status() != 200 || reply.body() == null) {
            throw new LinkUnavailableException("IAM refused the request");
        }
        return reply.body();
    }

    /** Returns only replies that carry an HTTP status. The adapter's timeouts bound the call. */
    private HttpResponseContext graph(HttpRequestContext request) throws LinkUnavailableException {
        HttpResponseContext reply;
        try {
            // Explicit correlation keeps profile worker threads free of thread-local state.
            var correlation = ThreadLocalState.hasCorrelationId()
                    ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString();
            reply = graph.request(request, correlation).getBody();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LinkUnavailableException("Microsoft Graph request interrupted");
        } catch (Exception failed) {
            throw new LinkUnavailableException("Microsoft Graph could not be reached");
        }
        if (reply == null || reply.status() == null || reply.failure() != null) {
            throw new LinkUnavailableException("Microsoft Graph could not be reached");
        }
        return reply;
    }

    /** The field's text, or null when it is missing, blank or not text. */
    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value != null && value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    @Override public String toString() { return "TeamsLinkProvider"; }
}
