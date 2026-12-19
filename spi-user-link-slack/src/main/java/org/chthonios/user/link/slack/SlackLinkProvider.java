package org.chthonios.user.link.slack;

import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.link.DeliveryAddress;
import org.chthonios.user.spi.link.LinkCandidate;
import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.chthonios.user.spi.link.LinkUnavailableException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One Slack workspace. The external ID is the Slack user ID, which an administrator asserts. An email address only
 * finds an unverified candidate for a profile: it never makes a link or an address. No message here carries an ID, an
 * email address or a reply, and nothing is logged.
 */
record SlackLinkProvider(String name, HttpAdapter api, String messageProvider) implements LinkProvider {
    private static final Pattern USER = Pattern.compile("[UW][A-Z0-9]{2,30}");
    /** Public and private channels. A direct message is not a group's channel. */
    private static final Pattern CHANNEL = Pattern.compile("[CG][A-Z0-9]{2,30}");
    private static final Map<String, String> ACCEPT_JSON = Map.of("Accept", "application/json");

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }

    @Override public String canonical(String externalId) {
        if (externalId == null || !USER.matcher(externalId).matches()) {
            throw new IllegalArgumentException("Invalid Slack user ID");
        }
        return externalId;
    }

    @Override public JsonNode summary(String externalId) throws LinkUnavailableException {
        if (externalId == null || !USER.matcher(externalId).matches()) {
            throw new LinkUnavailableException("Unknown Slack account");
        }
        var user = user("/users.info", Map.of("user", externalId), "user_not_found")
                .orElseThrow(() -> new LinkUnavailableException("Unknown Slack account"));
        if (!externalId.equals(text(user, "id"))) throw unusable();
        return summary(user);
    }

    @Override public List<LinkCandidate> match(SourcePrincipal principal) throws LinkUnavailableException {
        var email = principal == null ? null : principal.email();
        if (email == null || email.isBlank()) return List.of();
        var user = user("/users.lookupByEmail", Map.of("email", email.strip()), "users_not_found").orElse(null);
        if (user == null) return List.of();
        var id = text(user, "id");
        if (id == null || !USER.matcher(id).matches()) throw unusable();
        return List.of(new LinkCandidate(id, summary(user)));
    }

    @Override public Optional<DeliveryAddress> address(String externalId) {
        return target(USER, externalId);
    }

    @Override public Optional<DeliveryAddress> channel(String target) {
        return target(CHANNEL, target);
    }

    private Optional<DeliveryAddress> target(Pattern form, String id) {
        return id != null && form.matcher(id).matches()
                ? Optional.of(new DeliveryAddress("im", messageProvider, id)) : Optional.empty();
    }

    private static JsonNode summary(JsonNode user) {
        var deleted = user.get("deleted");
        var summary = JsonNodeFactory.instance.objectNode().put("name", text(user, "name"))
                .put("realName", text(user, "real_name")).put("displayName", text(user.path("profile"), "display_name"));
        if (deleted != null && deleted.isBoolean()) summary.put("active", !deleted.booleanValue());
        else summary.putNull("active");
        return summary;
    }

    /** The user of a reply, or empty when Slack answers with {@code absent}. Slack refuses with HTTP 200. */
    private Optional<JsonNode> user(String path, Map<String, String> query, String absent)
            throws LinkUnavailableException {
        var reply = call(path, query);
        var body = reply.body();
        if (reply.status() != 200 || body == null || !body.path("ok").isBoolean()) throw unusable();
        if (!body.get("ok").booleanValue()) {
            if (absent.equals(text(body, "error"))) return Optional.empty();
            throw new LinkUnavailableException("Slack refused the request");
        }
        if (!body.path("user").isObject()) throw unusable();
        return Optional.of(body.get("user"));
    }

    /** Returns only replies that carry an HTTP status. The adapter's timeouts bound the call. */
    private HttpResponseContext call(String path, Map<String, String> query) throws LinkUnavailableException {
        HttpResponseContext reply;
        try {
            // Explicit correlation keeps profile worker threads free of thread-local state.
            var correlation = ThreadLocalState.hasCorrelationId()
                    ? ThreadLocalState.getCorrelationId() : UUID.randomUUID().toString();
            reply = api.request(new HttpRequestContext(ACCEPT_JSON, query, "GET", path, null), correlation).getBody();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LinkUnavailableException("Slack request interrupted");
        } catch (Exception failed) {
            throw new LinkUnavailableException("Slack could not be reached");
        }
        if (reply == null || reply.status() == null) {
            var late = reply != null && reply.failure() != null && "TIMEOUT".equals(reply.failure().code());
            throw new LinkUnavailableException(late ? "Slack did not answer in time" : "Slack could not be reached");
        }
        if (reply.failure() != null) throw unusable();
        return reply;
    }

    private static LinkUnavailableException unusable() {
        return new LinkUnavailableException("Slack answered unusably");
    }

    /** The field's text, or null when it is missing, blank or not text. */
    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value != null && value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    @Override public String toString() { return "SlackLinkProvider"; }
}
