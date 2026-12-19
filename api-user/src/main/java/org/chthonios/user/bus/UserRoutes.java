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
import org.chthonios.core.model.user.GroupSelector;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.user.conf.UserSecurity;
import org.chthonios.user.directory.DirectoryService;
import org.chthonios.user.link.GroupLinkService;
import org.chthonios.user.link.LinkService;
import org.chthonios.user.link.NoVouchedIdentityException;
import org.chthonios.user.preference.PreferenceService;
import org.chthonios.user.profile.ProfileSection.Viewer;
import org.chthonios.user.profile.ProfileService;
import org.chthonios.user.resolve.ResolveService;
import org.chthonios.user.service.UserAccess;
import org.chthonios.user.store.GroupLinkRecord;
import org.chthonios.user.store.LinkConflictException;
import org.chthonios.user.store.LinkRecord;
import org.chthonios.user.store.VersionConflictException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.USER_QUEUE;
import static org.chthonios.user.service.UserAccess.Operation.*;

/**
 * Directory reads and link administration over the bus and HTTP. A subject the caller's realm does not know is 404,
 * whether or not another realm knows it. A realm that has never loaded a snapshot is 503; one serving an old snapshot
 * answers and says so. A link reply never carries an external ID, and an external ID held by another subject's link is
 * 409. So is linking an account the identity provider does not vouch for, with the code {@code no-vouched-identity}.
 */
@Component
public final class UserRoutes extends RouteBuilder {
    public static final int MAX_BYTES = 64 * 1024;
    /** Resolve names up to 2000 users and groups of up to ~64 characters each: more than {@link #MAX_BYTES}. */
    public static final int MAX_RESOLVE_BYTES = 256 * 1024;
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
    private final PreferenceService preferences;
    private final GroupLinkService groupLinks;
    private final ResolveService resolver;

    /** Creates the routes and the queue address they consume. */
    public UserRoutes(Environment environment, HttpAddresses addresses, UserSecurity security, UserAccess access,
                      DirectoryService directory, ProfileService profiles, LinkService links,
                      PreferenceService preferences, GroupLinkService groupLinks, ResolveService resolver) {
        this.resolver = resolver;
        this.preferences = preferences;
        this.groupLinks = groupLinks;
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

    /** The most a request body for the operation may hold, in bytes. Only resolve may exceed 64 KiB. */
    public static int limit(Object operation) {
        return "resolve".equals(operation) ? MAX_RESOLVE_BYTES : MAX_BYTES;
    }

    /** Returns the address that the routes consume. */
    public String consumerUri() { return consumer; }

    /** A reply. {@code version} is the preferences version, set only on a successful preferences reply. */
    public record Reply(int status, String json, Long version) {
        /** Creates a reply that carries no version. */
        public Reply(int status, String json) { this(status, json, null); }
        /** Returns a refusal with an empty body. */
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
                case String text when text.length() <= limit(operation) -> text.getBytes(UTF_8);
                default -> throw new IllegalArgumentException();
            };
            reply = execute(caller, operation, bytes, message.getHeader(USER_VERSION));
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
        var replyHeaders = new HashMap<String, Object>(Map.of(CORRELATION_ID, correlation, USER_STATUS,
                Integer.toString(reply.status())));
        if (reply.version() != null) replyHeaders.put(USER_VERSION, Long.toString(reply.version()));
        message.setHeaders(replyHeaders);
        message.setBody(reply.json());
    }

    /** Both public HTTP and the bus enter here with a service-checked principal. */
    public Reply execute(AuthenticationDetails caller, String operation, byte[] body) {
        return execute(caller, operation, body, null);
    }

    /**
     * As above, with the version a preferences write expects: the {@code x-chth-user-version} header, which is one
     * decimal number. A write without it is 428; a malformed or stale one is 412. Other operations ignore it.
     */
    public Reply execute(AuthenticationDetails caller, String operation, byte[] body, Object version) {
        if (caller == null) return Reply.refused(401);
        if (body.length > limit(operation)) return Reply.refused(400);
        try {
            var result = dispatch(caller, operation, JSON.readTree(body), version);
            return new Reply(200, JSON.writeValueAsString(result),
                    result instanceof UserPreferences stored ? stored.version() : null);
        } catch (InvalidCredentialException invalid) {
            return Reply.refused(401);
        } catch (UnauthorisedAccessException denied) {
            return Reply.refused(403);
        } catch (NoSuchElementException missing) {
            return Reply.refused(404);
        } catch (LinkConflictException conflict) {
            return Reply.refused(409);
        } catch (NoVouchedIdentityException none) {
            return new Reply(409, "{\"code\":\"no-vouched-identity\"}");
        } catch (VersionConflictException stale) {
            return Reply.refused(412);
        } catch (PreconditionRequiredException required) {
            return Reply.refused(428);
        } catch (ServiceUnavailableException unavailable) {
            return Reply.refused(503);
        } catch (IllegalArgumentException | JacksonException invalid) {
            return Reply.refused(400);
        } catch (RuntimeException failure) {
            return Reply.refused(500);
        }
    }

    private static final class PreconditionRequiredException extends RuntimeException {
        PreconditionRequiredException() { super("Precondition required", null, false, false); }
    }

    private static final Pattern VERSION = Pattern.compile("0|[1-9][0-9]{0,17}");
    private static final TypeReference<Map<String, TypePreference>> TYPES = new TypeReference<>() {};

    private Object dispatch(AuthenticationDetails caller, String operation, JsonNode request, Object version)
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
            case "linkAttribute" -> {
                String realm = access.require(caller, SELF, null);
                fields(request, "instance");
                return view(links.linkAttribute(realm, caller.subject(), text(request, "instance")));
            }
            case "preferences" -> {
                String realm = access.require(caller, SELF, null);
                fields(request);
                return preferences.read(realm, caller.subject());
            }
            case "savePreferences" -> {
                String realm = access.require(caller, SELF, null);
                fields(request, "types");
                var types = request.path("types");
                if (!types.isObject()) throw new IllegalArgumentException();
                if (version == null) throw new PreconditionRequiredException();
                long expected = version instanceof String text && VERSION.matcher(text).matches()
                        ? Long.parseLong(text) : -1;
                if (expected < 0) throw new VersionConflictException();
                return preferences.write(realm, caller.subject(), expected, types(types));
            }
            case "resetPreferences" -> {
                String realm = access.require(caller, SELF, null);
                fields(request);
                return preferences.reset(realm, caller.subject());
            }
            case "resolve" -> {
                String realm = access.require(caller, RESOLVE, null);
                fields(request, "users", "groups", "type");
                return resolver.resolve(realm, resolveRequest(request));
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
            case "assertGroupLink" -> {
                String realm = access.require(caller, LINKS_ADMIN, group(request));
                fields(request, "group", "instance", "target");
                return view(groupLinks.assertChannel(realm, text(request, "group"), text(request, "instance"),
                        text(request, "target"), caller.subject()));
            }
            case "removeGroupLink" -> {
                String realm = access.require(caller, LINKS_ADMIN, group(request));
                fields(request, "group", "instance");
                groupLinks.remove(realm, text(request, "group"), text(request, "instance"), caller.subject());
                return new LinkView(text(request, "instance"), "admin", "revoked", null, null);
            }
            default -> throw new IllegalArgumentException();
        }
    }

    /** Every entry must be of its exact type: a null, a number for a name or an extra field is invalid. */
    private static ResolveRequest resolveRequest(JsonNode request) {
        var users = new ArrayList<String>();
        if (request.has("users")) {
            if (!request.get("users").isArray()) throw new IllegalArgumentException();
            for (var user : request.get("users")) {
                if (!user.isString()) throw new IllegalArgumentException();
                users.add(user.stringValue());
            }
        }
        var groups = new ArrayList<GroupSelector>();
        if (request.has("groups")) {
            if (!request.get("groups").isArray()) throw new IllegalArgumentException();
            for (var group : request.get("groups")) {
                if (!group.isObject()) throw new IllegalArgumentException();
                fields(group, "name", "expand");
                if (!group.path("name").isString() || !group.path("expand").isBoolean())
                    throw new IllegalArgumentException();
                groups.add(new GroupSelector(group.get("name").stringValue(), group.get("expand").booleanValue()));
            }
        }
        String type = null;
        if (request.has("type")) {
            if (!request.get("type").isString()) throw new IllegalArgumentException();
            type = request.get("type").stringValue();
        }
        return new ResolveRequest(users, groups, type);
    }

    private static String group(JsonNode request) {
        return request.path("group").isString() ? request.get("group").stringValue() : null;
    }

    /** A group channel as a reply shows it: the instance alone, never the target. */
    private static LinkView view(GroupLinkRecord link) {
        return new LinkView(link.instance(), "admin", "verified", link.assertedAt(), null);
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

    /** A body that decodes to a null entry is as invalid as any other. Nothing of the body goes in the exception. */
    private static UserPreferences types(JsonNode node) {
        try {
            return new UserPreferences(JSON.treeToValue(node, TYPES), 0);
        } catch (JacksonException | NullPointerException invalid) {
            throw new IllegalArgumentException();
        }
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
