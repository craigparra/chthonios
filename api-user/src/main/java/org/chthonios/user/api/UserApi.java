package org.chthonios.user.api;

import java.util.Map;
import org.chthonios.core.model.user.UserProfile;
import org.chthonios.core.model.user.UserPreferences;
import org.chthonios.core.model.user.UserCard;
import org.chthonios.core.model.user.TypePreference;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.OrgNode;
import org.chthonios.core.model.user.LinkView;
import org.chthonios.core.model.user.DirectoryPage;
import org.chthonios.core.model.user.DirectoryFacets;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.camel.ProducerTemplate;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.ClusterPassphrases;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.user.bus.UserRoutes;
import org.chthonios.user.bus.UserRoutes.Reply;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.chthonios.core.bus.Headers.*;

/** Serves the directory, profiles and links over HTTP, and the HTTP form of the user queue. */
@Tag(name = "User Service", description = "The people directory, profiles, linked accounts, notification preferences and recipient lookup.")
@ApiResponse(responseCode = "401", description = "The token is missing, invalid, expired or from a realm that is not trusted",
        content = @Content)
@ApiResponse(responseCode = "403", description = "The token is for another service, or lacks the scope that this needs",
        content = @Content)
@RestController
public final class UserApi {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final JsonMapper STRICT = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Pattern ETAG = Pattern.compile("\"(0|[1-9][0-9]{0,17})\"");
    private static final String[] FACETS = {"department", "division", "company", "location"};
    private final UserRoutes routes;
    private final ProducerTemplate producer;
    private final ClusterPassphrases keys;
    private final boolean http;

    /** Creates the API over the same operations as the queue. */
    public UserApi(UserRoutes routes, ProducerTemplate producer, ClusterPassphrases keys, HttpAddresses addresses) {
        this.routes = routes;
        this.producer = producer;
        this.keys = keys;
        http = addresses.httpMode();
    }

    /** Returns the authenticated caller, or null. */
    static AuthenticationDetails caller(Authentication principal) {
        return principal != null && principal.isAuthenticated()
                && principal.getPrincipal() instanceof AuthenticationDetails caller ? caller : null;
    }

    /** Searches the directory by text and facets. */
    @Operation(operationId = "searchDirectory", summary = "Searches the directory",
            description = "Needs the scope user:directory. A blank parameter counts as absent")
    @Parameter(name = "q", in = ParameterIn.QUERY, description = "Text to look for")
    @Parameter(name = "department", in = ParameterIn.QUERY, description = "The exact department. See the facets")
    @Parameter(name = "division", in = ParameterIn.QUERY, description = "The exact division. See the facets")
    @Parameter(name = "company", in = ParameterIn.QUERY, description = "The exact company. See the facets")
    @Parameter(name = "location", in = ParameterIn.QUERY, description = "The exact location. See the facets")
    @Parameter(name = "page", in = ParameterIn.QUERY, description = "The page, from 0", schema = @Schema(type = "integer", minimum = "0", defaultValue = "0"))
    @Parameter(name = "size", in = ParameterIn.QUERY, description = "The cards on a page", schema = @Schema(type = "integer", minimum = "1", maximum = "100", defaultValue = "25"))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = DirectoryPage.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/directory")
    public void search(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode();
        try {
            String text = parameter(request, "q");
            if (text != null) command.put("q", text);
            for (String facet : FACETS) {
                String value = parameter(request, facet);
                if (value != null) command.withObjectProperty("facets").put(facet, value);
            }
            for (String number : new String[]{"page", "size"}) {
                String value = parameter(request, number);
                if (value != null) command.put(number, Integer.parseInt(value));
            }
        } catch (IllegalArgumentException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "search", JSON.writeValueAsBytes(command)), false);
    }

    /** Returns the values that a search can filter by. */
    @Operation(summary = "Lists the departments, divisions, companies and locations to filter by",
            description = "Needs the scope user:directory")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = DirectoryFacets.class)))
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/directory/facets")
    public void facets(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "facets", JSON.createObjectNode());
    }

    /** Returns the reporting tree under a person. */
    @Operation(summary = "Gets the reporting tree",
            description = "Needs the scope user:directory")
    @Parameter(name = "root", in = ParameterIn.QUERY, description = "The subject at the top. Every tree when left out")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = OrgNode.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid", content = @Content)
    @ApiResponse(responseCode = "404", description = "The realm has no such person", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/directory/tree")
    public void tree(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode();
        try {
            String root = parameter(request, "root");
            if (root != null) command.put("root", root);
        } catch (IllegalArgumentException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "tree", JSON.writeValueAsBytes(command)), false);
    }

    /** Returns one person's card. */
    @Operation(summary = "Gets a person's card",
            description = "Needs the scope user:directory")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserCard.class)))
    @ApiResponse(responseCode = "404", description = "The realm has no such person", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/directory/cards/{subject}")
    public void card(HttpServletResponse response, Authentication principal, @Parameter(description = "The person's subject, as tokens name it") @PathVariable("subject") String subject)
            throws IOException {
        read(response, principal, "card", JSON.createObjectNode().put("subject", subject));
    }

    /** Returns one person's profile. */
    @Operation(summary = "Gets anyone's profile",
            description = "Needs the scope user:profile")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserProfile.class)))
    @ApiResponse(responseCode = "404", description = "The realm has no such person", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/profiles/{subject}")
    public void profile(HttpServletResponse response, Authentication principal,
                        @Parameter(description = "The person's subject, as tokens name it") @PathVariable("subject") String subject) throws IOException {
        read(response, principal, "profile", JSON.createObjectNode().put("subject", subject));
    }

    /** Returns the caller's own profile. */
    @Operation(operationId = "getOwnProfile", summary = "Gets the caller's own profile",
            description = "Needs the scope user:self. Only a person has a profile")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserProfile.class)))
    @ApiResponse(responseCode = "404", description = "The directory does not list the caller", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/me")
    public void me(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "me", JSON.createObjectNode());
    }

    /** Returns the caller's linked accounts. */
    @Operation(summary = "Lists the caller's linked accounts",
            description = "Needs the scope user:self")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            array = @ArraySchema(schema = @Schema(implementation = LinkView.class))))
    @ApiResponse(responseCode = "404", description = "The directory does not list the caller", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/me/links")
    public void links(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "links", JSON.createObjectNode());
    }

    /** Links the caller's own account that the identity provider vouches for. There is no body. */
    @Operation(summary = "Links the account that the caller's sign-in vouches for",
            description = "Needs the scope user:self. There is no body")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "400", description = "The instance does not link this way", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such instance, or the directory does not list the caller", content = @Content)
    @ApiResponse(responseCode = "409", description = "The sign-in vouches for no single account, or another person holds it (an empty object)", content = @Content(mediaType = "application/json",
            schema = @Schema(type = "object", example = "{\"code\":\"no-vouched-identity\"}")))
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PostMapping("/user/me/links/{instance}/attribute")
    public void linkAttribute(HttpServletResponse response, Authentication principal,
                              @Parameter(description = "The link instance's name") @PathVariable("instance") String instance) throws IOException {
        read(response, principal, "linkAttribute", JSON.createObjectNode().put("instance", instance));
    }

    /** The preferences and their version as the {@code ETag}: {@code "0"} when none are stored. */
    @Operation(summary = "Gets the caller's notification preferences",
            description = "Needs the scope user:self")
    @ApiResponse(responseCode = "200", description = "Ok",
            headers = @Header(name = "ETag", description = "The version of the preferences", schema = @Schema(type = "string", example = "\"3\"")), content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserPreferences.class)))
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @GetMapping("/user/me/preferences")
    public void preferences(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "preferences", JSON.createObjectNode());
    }

    /** Replaces the preferences. {@code If-Match} must be exactly one quoted version: none is 428, any other 412. */
    @Operation(summary = "Replaces the caller's notification preferences",
            description = "Needs the scope user:self",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "The preferences for each notification type",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = PreferencesBody.class))))
    @Parameter(name = "If-Match", in = ParameterIn.HEADER, required = true, description = "The ETag that was last read. Weak tags and * are refused",
            schema = @Schema(type = "string", example = "\"3\""))
    @ApiResponse(responseCode = "200", description = "Ok",
            headers = @Header(name = "ETag", description = "The version of the preferences", schema = @Schema(type = "string", example = "\"3\"")), content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserPreferences.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid", content = @Content)
    @ApiResponse(responseCode = "404", description = "The directory does not list the caller", content = @Content)
    @ApiResponse(responseCode = "412", description = "If-Match is not the stored version", content = @Content)
    @ApiResponse(responseCode = "428", description = "If-Match is missing", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PutMapping("/user/me/preferences")
    public void savePreferences(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
        var tags = Collections.list(request.getHeaders(HttpHeaders.IF_MATCH));
        String version = tags.isEmpty() ? null
                : tags.size() == 1 && ETAG.matcher(tags.getFirst()).matches()
                ? tags.getFirst().substring(1, tags.getFirst().length() - 1) : "invalid";
        write(response, routes.execute(caller, "savePreferences", bytes, version), false);
    }

    /** Resets the preferences to the defaults; the {@code ETag} is the new version, never one used before. */
    @Operation(summary = "Resets the caller's notification preferences",
            description = "Needs the scope user:self")
    @ApiResponse(responseCode = "200", description = "Ok",
            headers = @Header(name = "ETag", description = "The version of the preferences", schema = @Schema(type = "string", example = "\"3\"")), content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = UserPreferences.class)))
    @ApiResponse(responseCode = "404", description = "The directory does not list the caller", content = @Content)
    @ApiResponse(responseCode = "412", description = "Other writes kept changing the preferences. Try again", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @DeleteMapping("/user/me/preferences")
    public void resetPreferences(HttpServletResponse response, Authentication principal) throws IOException {
        read(response, principal, "resetPreferences", JSON.createObjectNode());
    }

    /**
     * Resolves users and groups into addresses. Only a client with {@code user:resolve} may; the body may be up to
     * 256 KiB and is never echoed.
     */
    @Operation(operationId = "resolveRecipients", summary = "Resolves users and groups into addresses",
            description = "Only a client with the scope user:resolve may do this. The reply holds personal contact details",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "Up to 256 KiB",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ResolveRequest.class))))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = ResolveReply.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid, too large or names too much", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PostMapping("/user/resolve")
    public void resolve(HttpServletRequest request, HttpServletResponse response, Authentication principal)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_RESOLVE_BYTES + 1);
        write(response, routes.execute(caller, "resolve", bytes), false);
    }

    /** The body is {@code {"externalId": "..."}} and nothing else. */
    @Operation(summary = "Links a person to an external account",
            description = "Needs the scope user:links:admin",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "The account's ID at the provider",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ExternalIdBody.class))))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid, or the instance refuses the ID", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such person, instance or link", content = @Content)
    @ApiResponse(responseCode = "409", description = "Another person holds the account", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PutMapping("/user/links/{subject}/{instance}")
    public void assertLink(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                           @Parameter(description = "The person's subject, as tokens name it") @PathVariable("subject") String subject, @Parameter(description = "The link instance's name") @PathVariable("instance") String instance)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("subject", subject).put("instance", instance);
        try {
            var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
            if (bytes.length > UserRoutes.MAX_BYTES) throw new IllegalArgumentException();
            var body = STRICT.readTree(bytes);
            if (body == null || !body.isObject() || body.size() != 1 || !body.path("externalId").isString())
                throw new IllegalArgumentException();
            command.put("externalId", body.get("externalId").stringValue());
        } catch (IllegalArgumentException | JacksonException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "assertLink", JSON.writeValueAsBytes(command)), false);
    }

    /** Suspends a person's link. */
    @Operation(summary = "Suspends a person's link",
            description = "Needs the scope user:links:admin")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "400", description = "The link is revoked", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such person, instance or link", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PostMapping("/user/links/{subject}/{instance}/suspend")
    public void suspendLink(HttpServletResponse response, Authentication principal,
                            @Parameter(description = "The person's subject, as tokens name it") @PathVariable("subject") String subject, @Parameter(description = "The link instance's name") @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "suspendLink", JSON.createObjectNode().put("subject", subject)
                .put("instance", instance));
    }

    /** Removes a person's link. */
    @Operation(summary = "Revokes a person's link",
            description = "Needs the scope user:links:admin")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "400", description = "The link cannot be revoked", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such person, instance or link", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @DeleteMapping("/user/links/{subject}/{instance}")
    public void revokeLink(HttpServletResponse response, Authentication principal,
                           @Parameter(description = "The person's subject, as tokens name it") @PathVariable("subject") String subject, @Parameter(description = "The link instance's name") @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "revokeLink", JSON.createObjectNode().put("subject", subject)
                .put("instance", instance));
    }

    /** The body is {@code {"target": "..."}} and nothing else. The target is never echoed. */
    @Operation(summary = "Gives a group a channel",
            description = "Needs the scope user:links:admin. The reply never holds the target",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, description = "The channel's ID at the provider",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = TargetBody.class))))
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "400", description = "The request is invalid, or the instance refuses the target", content = @Content)
    @ApiResponse(responseCode = "404", description = "There is no such group, instance or channel", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @PutMapping("/user/groups/{name}/links/{instance}")
    public void assertGroupLink(HttpServletRequest request, HttpServletResponse response, Authentication principal,
                                @Parameter(description = "The group's name") @PathVariable("name") String name, @Parameter(description = "The link instance's name") @PathVariable("instance") String instance)
            throws IOException {
        var caller = caller(principal);
        if (caller == null) {
            write(response, Reply.refused(401), false);
            return;
        }
        var command = JSON.createObjectNode().put("group", name).put("instance", instance);
        try {
            var bytes = request.getInputStream().readNBytes(UserRoutes.MAX_BYTES + 1);
            if (bytes.length > UserRoutes.MAX_BYTES) throw new IllegalArgumentException();
            var body = STRICT.readTree(bytes);
            if (body == null || !body.isObject() || body.size() != 1 || !body.path("target").isString())
                throw new IllegalArgumentException();
            command.put("target", body.get("target").stringValue());
        } catch (IllegalArgumentException | JacksonException invalid) {
            write(response, Reply.refused(400), false);
            return;
        }
        write(response, routes.execute(caller, "assertGroupLink", JSON.writeValueAsBytes(command)), false);
    }

    /** Removes a group's channel. */
    @Operation(summary = "Removes a group's channel",
            description = "Needs the scope user:links:admin")
    @ApiResponse(responseCode = "200", description = "Ok", content = @Content(mediaType = "application/json",
            schema = @Schema(implementation = LinkView.class)))
    @ApiResponse(responseCode = "404", description = "There is no such group, instance or channel", content = @Content)
    @ApiResponse(responseCode = "503", description = "The realm has no directory snapshot yet, or something this depends on is unavailable", content = @Content)
    @DeleteMapping("/user/groups/{name}/links/{instance}")
    public void removeGroupLink(HttpServletResponse response, Authentication principal,
                                @Parameter(description = "The group's name") @PathVariable("name") String name, @Parameter(description = "The link instance's name") @PathVariable("instance") String instance)
            throws IOException {
        read(response, principal, "removeGroupLink", JSON.createObjectNode().put("group", name)
                .put("instance", instance));
    }

    private void read(HttpServletResponse response, Authentication principal, String operation, ObjectNode command)
            throws IOException {
        write(response, routes.execute(caller(principal), operation, JSON.writeValueAsBytes(command)), false);
    }

    /** One value at most. A blank value counts as absent, as an empty form field would. */
    private static String parameter(HttpServletRequest request, String name) {
        var values = request.getParameterValues(name);
        if (values == null) return null;
        if (values.length != 1) throw new IllegalArgumentException();
        return values[0].isBlank() ? null : values[0];
    }

    /** Accepts a queue request over HTTP from another service in the cluster. */
    @Hidden // For cluster peers only.
    @PostMapping("/user/exchange/user")
    public void exchange(HttpServletRequest request, HttpServletResponse response, @RequestHeader HttpHeaders headers)
            throws IOException {
        if (!http) {
            response.setStatus(404);
            return;
        }
        if (headers.getOrEmpty(CLUSTER_PASSPHRASE).size() != 1 || !keys.accepts(headers.getFirst(CLUSTER_PASSPHRASE))) {
            response.setStatus(401);
            return;
        }
        String correlation = headers.getFirst(CORRELATION_ID);
        if (correlation == null || correlation.isBlank()) correlation = UUID.randomUUID().toString();
        response.setHeader(CORRELATION_ID, correlation);
        try {
            write(response, relay(headers, correlation, request), true);
        } catch (RuntimeException failed) {
            response.setStatus(502);
        }
    }

    private Reply relay(HttpHeaders headers, String correlation, HttpServletRequest request) throws IOException {
        var bytes = request.getInputStream().readNBytes(UserRoutes.limit(headers.getFirst(USER_OPERATION)) + 1);
        var exchange = producer.request(routes.consumerUri(), input -> {
            var message = input.getMessage();
            message.setHeader(CORRELATION_ID, correlation);
            message.setHeader(IAM_TOKEN, headers.getFirst(IAM_TOKEN));
            message.setHeader(USER_OPERATION, headers.getFirst(USER_OPERATION));
            if (headers.getFirst(USER_VERSION) != null) message.setHeader(USER_VERSION, headers.getFirst(USER_VERSION));
            message.setBody(bytes);
        });
        var message = exchange.getMessage();
        if (exchange.isFailed() || !correlation.equals(message.getHeader(CORRELATION_ID))
                || !(message.getHeader(USER_STATUS) instanceof String status) || !status.matches("200|[45][0-9]{2}")
                || !(message.getBody() instanceof String body)) throw new IllegalStateException();
        return new Reply(Integer.parseInt(status), body, message.getHeader(USER_VERSION) instanceof String version
                && version.matches("0|[1-9][0-9]{0,17}") ? Long.parseLong(version) : null);
    }

    private static void write(HttpServletResponse response, Reply reply, boolean peer) throws IOException {
        if (!peer && reply.status() == 401) response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        response.setHeader(USER_STATUS, Integer.toString(reply.status()));
        if (reply.version() != null) {
            if (peer) response.setHeader(USER_VERSION, Long.toString(reply.version()));
            else response.setHeader(HttpHeaders.ETAG, "\"" + reply.version() + "\"");
        }
        response.setStatus(peer ? 200 : reply.status());
        response.setContentType("application/json");
        response.getOutputStream().write(reply.json().getBytes(UTF_8));
    }

    /** The body that replaces preferences, for the API description. */
    @Schema(requiredProperties = "types")
    private record PreferencesBody(Map<String, TypePreference> types) {}

    /** The body that links a person, for the API description. */
    @Schema(requiredProperties = "externalId")
    private record ExternalIdBody(String externalId) {}

    /** The body that gives a group a channel, for the API description. */
    @Schema(requiredProperties = "target")
    private record TargetBody(String target) {}
}
