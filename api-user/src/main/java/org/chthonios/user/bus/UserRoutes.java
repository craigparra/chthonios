package org.chthonios.user.bus;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.trait.message.MessageTrait;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.user.conf.UserSecurity;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.profile.ProfileSection.Viewer;
import org.chthonios.user.profile.ProfileService;
import org.chthonios.user.service.UserAccess;
import org.chthonios.user.store.LinkConflictException;
import org.chthonios.user.store.LinkRecord;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.USER_QUEUE;
import static org.chthonios.user.service.UserAccess.Operation.*;

/**
 * Directory reads and link administration over the bus and HTTP. A subject the caller's realm does not know is 404,
 * whether or not another realm knows it. A realm that has never loaded a snapshot is 503; one serving an old snapshot
 * answers and says so. A link reply never carries an external ID, and an external ID held by another subject's link is
 * 409.
 */
@Component
public final class UserRoutes extends RouteBuilder {
    public static final int MAX_BYTES = 64 * 1024;
    public static final int DEFAULT_SIZE = 25;
    public static final int MAX_SIZE = 100;
    private static final Set<String> FACETS = Set.of("department", "division", "company", "location");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final String consumer;
    private final UserSecurity security;
    private final UserAccess access;
    private final DirectoryService directory;
    private final ProfileService profiles;
    private final LinkService links;

    public UserRoutes(Environment environment, HttpAddresses addresses, UserSecurity security, UserAccess access,
                      DirectoryService directory, ProfileService profiles, LinkService links) {
        this.security = security;
        this.access = access;
        this.directory = directory;
        this.profiles = profiles;
        this.links = links;
        String uri = environment.getProperty("chthonios.service.user.queue.uri", addresses.queuePrefix() + USER_QUEUE);
        if (!uri.matches("(direct:|jms:queue:)[A-Za-z0-9_.-]+([?].+)?")
                || addresses.httpMode() && !uri.startsWith("direct:"))
            throw new IllegalArgumentException("Invalid user consumer");
        consumer = addresses.registerServiceQueue(USER_QUEUE, uri);
    }

    @Override public void configure() {
        errorHandler(noErrorHandler());
        from(consumer).routeId("User - Directory").process(this::receive);
    }

    public String consumerUri() { return consumer; }

    public record Reply(int status, String json) {
        public static Reply refused(int status) { return new Reply(status, "{}"); }
        @Override public String toString() { return "User reply " + status; }
    }

    private void receive(Exchange exchange) {
        var message = exchange.getMessage();
        var previous = ThreadLocalState.headers.get();
        ThreadLocalState.headers.remove();
        String correlation = UUID.randomUUID().toString();
        Reply reply;
        try {
            if (message.getHeader(CORRELATION_ID) != null) {
                if (!(message.getHeader(CORRELATION_ID) instanceof String id) || id.isBlank()
                        || id.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
                correlation = id;
            }
            ThreadLocalState.putCorrelationId(correlation);
            var caller = security.check(message.getHeader(IAM_TOKEN) instanceof String token ? token : null);
            if (!(message.getHeader(USER_OPERATION) instanceof String operation)) throw new IllegalArgumentException();
            var bytes = switch (message.getBody()) {
                case byte[] raw -> raw;
                case String text when text.length() <= MAX_BYTES -> text.getBytes(UTF_8);
                default -> throw new IllegalArgumentException();
            };
            reply = execute(caller, operation, bytes);
        } catch (InvalidCredentialException invalid) {
            reply = Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            reply = Reply.refused(403);
        } catch (ServiceUnavailableException unavailable) {
            reply = Reply.refused(503);
        } catch (IllegalArgumentException invalid) {
            reply = Reply.refused(400);
        } catch (RuntimeException failure) {
            reply = Reply.refused(500);
        } finally {
            ThreadLocalState.headers.set(previous);
        }
        exchange.getProperties().clear();
        exchange.removeProperty(Exchange.EXCEPTION_CAUGHT);
        message.setPayloadForTrait(MessageTrait.ATTACHMENTS, null);
        message.setHeaders(Map.of(CORRELATION_ID, correlation, USER_STATUS, Integer.toString(reply.status())));
        message.setBody(reply.json());
    }

    /** Both public HTTP and the bus enter here with a service-checked principal. */
    public Reply execute(AuthenticationDetails caller, String operation, byte[] body) {
        if (caller == null) return Reply.refused(401);
        if (body.length > MAX_BYTES) return Reply.refused(400);
        try {
            var result = dispatch(caller, operation, JSON.readTree(body));
            return new Reply(200, JSON.writeValueAsString(result));
        } catch (InvalidCredentialException invalid) {
            return Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            return Reply.refused(403);
        } catch (NoSuchElementException missing) {
            return Reply.refused(404);
        } catch (LinkConflictException conflict) {
            return Reply.refused(409);
        } catch (ServiceUnavailableException unavailable) {
            return Reply.refused(503);
        } catch (IllegalArgumentException | JacksonException invalid) {
            return Reply.refused(400);
        } catch (RuntimeException failure) {
            return Reply.refused(500);
        }
    }

    private Object dispatch(AuthenticationDetails caller, String operation, JsonNode request)
            throws InvalidCredentialException, UnauthorisedAccessException, ServiceUnavailableException {
        if (!request.isObject()) throw new IllegalArgumentException();
        switch (operation) {
            case "search" -> {
                String realm = access.require(caller, DIRECTORY, null);
                fields(request, "q", "facets", "page", "size");
                String text = request.has("q") ? text(request, "q") : null;
                var facets = facets(request);
                int page = request.has("page") ? number(request.get("page"), 0, Integer.MAX_VALUE) : 0;
                int size = request.has("size") ? number(request.get("size"), 1, MAX_SIZE) : DEFAULT_SIZE;
                loaded(realm);
                return directory.search(realm, text, facets, page, size);
            }
            case "facets" -> {
                String realm = access.require(caller, DIRECTORY, null);
                fields(request);
                loaded(realm);
                return directory.facets(realm);
            }
            case "tree" -> {
                String realm = access.require(caller, DIRECTORY, null);
                fields(request, "root");
                String root = request.has("root") ? text(request, "root") : null;
                loaded(realm);
                return directory.tree(realm, root);
            }
            case "card" -> {
                String realm = access.require(caller, DIRECTORY, null);
                fields(request, "subject");
                String subject = text(request, "subject");
                loaded(realm);
                return directory.card(realm, subject).orElseThrow();
            }
            case "profile" -> {
                String subject = subject(request);
                String realm = access.require(caller, PROFILE, subject);
                fields(request, "subject");
                loaded(realm);
                return profiles.profile(realm, subject, viewer(caller)).orElseThrow();
            }
            case "me" -> {
                String realm = access.require(caller, SELF, null);
                fields(request);
                loaded(realm);
                return profiles.profile(realm, caller.subject(), viewer(caller)).orElseThrow();
            }
            case "links" -> {
                String realm = access.require(caller, SELF, null);
                fields(request);
                // Links stored under another anchor belonged to an earlier holder of the username: never shown.
                String anchor = links.anchor(realm, caller.subject());
                return links.links(realm, caller.subject()).stream()
                        .filter(link -> anchor.equals(link.anchor()) && !"revoked".equals(link.status()))
                        .map(UserRoutes::view).toList();
            }
            case "assertLink" -> {
                String realm = access.require(caller, LINKS_ADMIN, subject(request));
                fields(request, "subject", "instance", "externalId");
                return view(links.assertLink(realm, text(request, "subject"), text(request, "instance"),
                        text(request, "externalId"), caller.subject()));
            }
            case "suspendLink" -> {
                String realm = access.require(caller, LINKS_ADMIN, subject(request));
                fields(request, "subject", "instance");
                return view(links.suspend(realm, text(request, "subject"), text(request, "instance"),
                        caller.subject()));
            }
            case "revokeLink" -> {
                String realm = access.require(caller, LINKS_ADMIN, subject(request));
                fields(request, "subject", "instance");
                return view(links.revoke(realm, text(request, "subject"), text(request, "instance"),
                        caller.subject()));
            }
            default -> throw new IllegalArgumentException();
        }
    }

    /** Unverified matches go only to a caller holding {@code user:profile}, even on their own profile. */
    private static Viewer viewer(AuthenticationDetails caller) {
        return new Viewer(caller.subject(), caller.has(PROFILE.scope()));
    }

    /** The subject a request names, or null. The access check refuses a missing one after checking the scope. */
    private static String subject(JsonNode request) {
        return request.path("subject").isString() ? request.get("subject").stringValue() : null;
    }

    /** A link as a reply shows it: no external ID, anchors or provider summary. */
    private static LinkView view(LinkRecord link) {
        return new LinkView(link.instance(), link.method(), link.status(), link.verifiedAt(), null);
    }

    /** Only a realm that has never loaded is unavailable. A stale snapshot still answers, marked stale. */
    private void loaded(String realm) throws ServiceUnavailableException {
        if (directory.snapshot(realm).isEmpty()) throw new ServiceUnavailableException();
    }

    private static Map<String, String> facets(JsonNode request) {
        var facets = new HashMap<String, String>();
        if (!request.has("facets")) return facets;
        var node = request.get("facets");
        if (!node.isObject() || !FACETS.containsAll(node.propertyNames())) throw new IllegalArgumentException();
        for (String name : node.propertyNames()) facets.put(name, text(node, name));
        return facets;
    }

    private static void fields(JsonNode request, String... allowed) {
        if (!Set.of(allowed).containsAll(request.propertyNames())) throw new IllegalArgumentException();
    }

    private static String text(JsonNode node, String field) {
        if (!node.path(field).isString() || node.get(field).stringValue().isBlank()) throw new IllegalArgumentException();
        return node.get(field).stringValue();
    }

    private static int number(JsonNode value, int min, int max) {
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max)
            throw new IllegalArgumentException();
        return value.intValue();
    }
}
