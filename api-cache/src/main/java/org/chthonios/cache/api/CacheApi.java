package org.chthonios.cache.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.beans.factory.annotation.Value;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.cache.service.CacheService;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.CACHE_QUEUE_URI;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.CACHE_API_PATH;

/**
 * HTTP endpoints for the {@link CacheService}.
 *
 * @since 1.0.0
 */
@Tag(name = "Cache Service", description = "This project contains a simple distributed cache service, with both map and list (queue & stack) semantics.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@SecurityRequirements
@RestController()
@RequestMapping(CACHE_API_PATH)
public class CacheApi extends AbstractMessageApi {

    private final Cache sdk;

    /** {@inheritDoc} */
    @Override
    protected Cache getSdk() {
        return sdk;
    }

    @Value(CACHE_QUEUE_URI)
    private String consumerUri;

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    private final CacheService cacheService;

    /**
     * Creates the cache controller with its REST service and base-path message binding.
     *
     * @param cacheService service for the REST operations
     * @param sdk SDK for the base-path POST
     */
    public CacheApi(CacheService cacheService, Cache sdk) {
        this.sdk = sdk;
        this.cacheService = cacheService;
    }

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return null;
    }

    /**
     * HTTP endpoint that stores a key-value pair in the specified namespace.
     *
     * <p>Accepts the value as a request body (plain text or JSON). Namespace, key,
     * passphrase, TTL, and idle values may be supplied via path/query parameters or
     * overridden by secure request headers.</p>
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param key       the cache key path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @param ttl       optional time-to-live in seconds (overridden by header if present)
     * @param idle      optional max idle time in seconds (overridden by header if present)
     * @param content   the request body containing the value to store
     * @return the stored value formatted for the response content type
     * @throws Exception if the cache put fails or the namespace secret is invalid
     */
    @PostMapping(value = "/put/{namespace}/{key}", consumes = {"text/plain", "text/plain;charset=UTF-8","application/json"}, produces = {"application/json","text/plain"})
    @Operation(operationId = "cachePut", summary = "Puts a key value pair in a namespace",
            description= "Stores a key value pair for a namespace (optionally secured with a secret), for a given time-to-live (ttl)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "key", description = "The key of the value to put", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = "ttl", description = "The time-to-live of the cache value (in seconds)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3600")),
            @Parameter(name = "idle", description = "The max idle of the cache value (in seconds)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3600")),
            @Parameter(name = CACHE_KEY, description = "The key of the value to put", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            @Parameter(name = CACHE_TTL, description = "The time-to-live of the cache value (in seconds)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="3600")),
            @Parameter(name = CACHE_IDLE, description = "The max idle of the cache value (in seconds)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="3600")),
            })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "value to add",content = @Content( schema = @Schema(type = "string", example ="value")))

    public Object postPut(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @PathVariable(name = "key") String key,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations,
                @RequestParam(required = false, name = "ttl") String ttl,
                @RequestParam(required = false, name = "idle") String idle,
                @RequestBody String content) throws Exception {
        return formatResponseContent(request, response,put (request, response, namespace, passphrase, salt, iterations, key,  unmarshallRequestContent(request,content), ttl, idle));
    }

    /**
     * HTTP endpoint that stashes a text value and returns a key that can read it once.
     *
     * <p>The value is taken as text and never parsed, so it comes back unchanged.</p>
     *
     * @param request  the HTTP servlet request (used to read the time-to-live header)
     * @param response the HTTP servlet response
     * @param ttl      optional time-to-live in seconds (overridden by header if present)
     * @param content  the text to stash
     * @return the generated key formatted for the response content type
     * @throws Exception if the value or time-to-live is refused or the stash fails
     */
    @PostMapping(value = "/stash", consumes = "text/plain", produces = {"application/json","text/plain"})
    @Operation(summary = "Stashes a value for a one-time key",
            description= "Stores a text value for a given time-to-live (ttl) and returns a generated key. The first unstash with that key removes and returns the value")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Zk3vT0c5m1QwX8yRb2LhN7dGf4sJpA9uEi6oKtVxC-_")), @Content(mediaType = "text/plain", schema = @Schema(example = "Zk3vT0c5m1QwX8yRb2LhN7dGf4sJpA9uEi6oKtVxC-_"))}),
            @ApiResponse(responseCode = "400", description = "The value is empty or the time-to-live is not positive.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Stash value is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Stash value is empty or null."))}),
    } )
    @Parameters({
            @Parameter(name = "ttl", description = "The time-to-live of the stashed value (in seconds)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3600")),
            @Parameter(name = CACHE_TTL, description = "The time-to-live of the stashed value (in seconds)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="3600")),
            })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "text to stash",content = @Content(mediaType = "text/plain", schema = @Schema(type = "string", example ="value")))
    public String postStash(HttpServletRequest request, HttpServletResponse response,
                @RequestParam(required = false, name = "ttl") String ttl,
                @RequestBody(required = false) String content) throws Exception {
        String selectedTtl = headerOrParameter(request, CACHE_TTL, ttl);
        return stashReply(request, response, withRequestContext(response, getHeaders(request),
                () -> cacheService.stash(content, selectedTtl)));
    }

    /**
     * HTTP endpoint that removes and returns a stashed value.
     *
     * <p>It is a POST with the key in the body, so that link previews cannot use up a key and keys stay
     * out of access logs.</p>
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param key      the key returned by the stash endpoint
     * @return the stashed text formatted for the response content type
     * @throws Exception if the key is empty, unknown, expired or already used
     */
    @PostMapping(value = "/unstash", consumes = "text/plain", produces = {"application/json","text/plain"})
    @Operation(summary = "Removes (and returns) a stashed value",
            description= "Removes (and returns) the value stashed under a key. A key works once")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "The key is empty.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Stash key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Stash key is empty or null."))}),
            @ApiResponse(responseCode = "404", description = "The key is unknown, expired or already used.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Stash key is unknown, expired or already used.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Stash key is unknown, expired or already used."))}),
    } )
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "key of the stashed value",content = @Content(mediaType = "text/plain", schema = @Schema(type = "string", example ="Zk3vT0c5m1QwX8yRb2LhN7dGf4sJpA9uEi6oKtVxC-_")))
    public String postUnstash(HttpServletRequest request, HttpServletResponse response,
                @RequestBody(required = false) String key) throws Exception {
        return stashReply(request, response, withRequestContext(response, getHeaders(request),
                () -> cacheService.unstash(key)));
    }

    /** Formats a stash reply, declaring UTF-8 on text: a client that guesses wrongly cannot read it again. */
    private String stashReply(HttpServletRequest request, HttpServletResponse response, String text) throws Exception {
        String content = formatResponseContent(request, response, text);
        if ("text/plain".equals(response.getHeader("Content-Type"))) {
            response.setHeader("Content-Type", "text/plain;charset=UTF-8");
        }
        return content;
    }

    /**
     * HTTP endpoint that retrieves a value by key from the specified namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param key       the cache key path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the decrypted value formatted for the response content type
     * @throws Exception if the cache get fails or the namespace secret is invalid
     */
    @GetMapping(value = "/get/{namespace}/{key}", produces = {"application/json","text/plain"})
    @Operation(operationId = "cacheGet", summary = "Gets a key value pair from a namespace",
            description= "Gets a key value pair for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "key", description = "The key of the value to get", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_KEY, description = "The key of the value to get", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getGetMap(HttpServletRequest request, HttpServletResponse response,
                  @PathVariable(name = "namespace") String namespace,
                  @PathVariable(name = "key") String key,
                  @RequestParam(required = false, name = "passphrase") String passphrase,
                  @RequestParam(required = false, name = "salt") String salt,
                  @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,get(request, response, namespace, passphrase, salt, iterations, key));
    }

    /**
     * HTTP endpoint that removes (and returns) a value by key from the specified namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param key       the cache key path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the removed value formatted for the response content type
     * @throws Exception if the cache remove fails or the namespace secret is invalid
     */
    @GetMapping(value = "/remove/{namespace}/{key}", produces = {"application/json","text/plain"})
    @Operation(operationId = "cacheRemove", summary = "Removes (and returns) a key value pair from a namespace",
            description= "Removes (and returns) a key value pair for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "key", description = "The key of the value to remove", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_KEY, description = "The key of the value to remove", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getRemove(HttpServletRequest request, HttpServletResponse response,
                  @PathVariable(name = "namespace") String namespace,
                  @PathVariable(name = "key") String key,
                  @RequestParam(required = false, name = "passphrase") String passphrase,
                  @RequestParam(required = false, name = "salt") String salt,
                  @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,remove(request, response, namespace, passphrase, salt, iterations, key));
    }

    /**
     * HTTP endpoint that evicts (and returns) a value by key from the specified namespace.
     *
     * <p>Eviction removes the entry from the distributed cache without waiting for TTL
     * expiry. Unlike remove, the value is returned in its raw (encrypted) form.</p>
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param key       the cache key path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the evicted value formatted for the response content type
     * @throws Exception if the cache evict fails or the namespace secret is invalid
     */
    @GetMapping(value = "/evict/{namespace}/{key}", produces = {"application/json","text/plain"})
    @Operation(summary = "Evicts (and returns) a key value pair from a namespace",
            description= "Evicts (and returns) a key value pair for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "key", description = "The key of the value to evict", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_KEY, description = "The key of the value to evict", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getEvict(HttpServletRequest request, HttpServletResponse response,
                 @PathVariable(name = "namespace") String namespace,
                 @PathVariable(name = "key") String key,
                 @RequestParam(required = false, name = "passphrase") String passphrase,
                 @RequestParam(required = false, name = "salt") String salt,
                 @RequestParam(required = false, name = "iterations") String iterations)throws Exception {
        return formatResponseContent(request, response,evict(request, response, namespace, passphrase, salt, iterations, key));
    }

    /**
     * HTTP endpoint that clears all key-value pairs from the specified namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @throws Exception if the cache clear fails or the namespace secret is invalid
     */
    @GetMapping(value = "/clear/{namespace}", produces = {"application/json","text/plain"})
    @Operation(operationId = "cacheClear", summary = "Clears all key value pairs from a namespace",
            description= "Clears all key value pairs for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The namespace is empty", content = @Content),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })

    public void getClear(HttpServletRequest request, HttpServletResponse response,
                 @PathVariable(name = "namespace") String namespace,
                 @RequestParam(required = false, name = "passphrase") String passphrase,
                 @RequestParam(required = false, name = "salt") String salt,
                 @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        clear(request, response, namespace, passphrase, salt, iterations);
    }

    /**
     * HTTP endpoint that inserts a value at the specified index in the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param index     the zero-based list index path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @param content   the request body containing the value to insert
     * @return the inserted value formatted for the response content type
     * @throws Exception if the cache add fails or the namespace secret is invalid
     */
    @PostMapping(value = "/add/{namespace}/index/{index}", consumes = {"text/plain", "text/plain;charset=UTF-8","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Adds a value at an index in a namespace",
            description= "Adds a value at an index in a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "List value is empty or null, or the index is outside the list.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "List value is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "List value is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "index", description = "The index of the value to add", in = ParameterIn.PATH, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to add", in = ParameterIn.HEADER, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "value to add",content = @Content( schema = @Schema(type = "string", example ="value")))

    public String postAdd(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @PathVariable(name = "index") int index,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations,
                @RequestBody String content) throws Exception {
        return formatResponseContent(request, response,add (request, response, namespace, passphrase, salt, iterations, unmarshallRequestContent(request,content), index));
    }

    /**
     * HTTP endpoint that retrieves a value by list index from the specified namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param index     the zero-based list index path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the value at the specified index formatted for the response content type
     * @throws Exception if the cache get fails or the namespace secret is invalid
     */
    @GetMapping(value = "/get/{namespace}/index/{index}", produces = {"application/json","text/plain"})
    @Operation(summary = "Gets a value by index from a namespace",
            description= "Gets a value by index from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "The list has no such index.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "index", description = "The index of the value to get", in = ParameterIn.PATH, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to get", in = ParameterIn.HEADER, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getGetList(HttpServletRequest request, HttpServletResponse response,
                   @PathVariable(name = "namespace") String namespace,
                   @PathVariable(name = "index") int index,
                   @RequestParam(required = false, name = "passphrase") String passphrase,
                   @RequestParam(required = false, name = "salt") String salt,
                   @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,get(request, response, namespace, passphrase, salt, iterations, index));
    }

    /**
     * HTTP endpoint that removes a value by list index from the specified namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param index     the zero-based list index path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the removed value formatted for the response content type
     * @throws Exception if the cache remove fails or the namespace secret is invalid
     */
    @GetMapping(value = "/remove/{namespace}/index/{index}", produces = {"application/json","text/plain"})
    @Operation(operationId = "cacheRemoveAt", summary = "Removes (and returns) a value by index from a namespace",
            description= "Removes (and returns) a value by index from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "The list has no such index.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "index", description = "The index of the value to remove", in = ParameterIn.PATH, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to remove", in = ParameterIn.HEADER, schema = @Schema(type = "integer", example ="10")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getRemove(HttpServletRequest request, HttpServletResponse response,
                  @PathVariable(name = "namespace") String namespace,
                  @PathVariable(name = "index") int index,
                  @RequestParam(required = false, name = "passphrase") String passphrase,
                  @RequestParam(required = false, name = "salt") String salt,
                  @RequestParam(required = false, name = "iterations") String iterations)throws Exception {
        return formatResponseContent(request, response,remove(request, response, namespace, passphrase, salt, iterations, index));
    }

    /**
     * HTTP endpoint that pushes a value to the top (LIFO) of the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @param content   the request body containing the value to push
     * @return the pushed value formatted for the response content type
     * @throws Exception if the cache push fails or the namespace secret is invalid
     */
    @PostMapping(value = "/push/{namespace}", consumes = {"text/plain", "text/plain;charset=UTF-8","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Pushes a value to the top (FILO) of a namespace",
            description= "Pushes a value to the top (FILO) of a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "List value is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "List value is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "List value is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "value to push",content = @Content( schema = @Schema(type = "string", example ="value")))

    public String postPush(HttpServletRequest request, HttpServletResponse response,
                 @PathVariable(name = "namespace") String namespace,
                 @RequestParam(required = false, name = "passphrase") String passphrase,
                 @RequestParam(required = false, name = "salt") String salt,
                 @RequestParam(required = false, name = "iterations") String iterations,
                 @RequestBody String content)throws Exception {
        return formatResponseContent(request, response,push (request, response, namespace, passphrase, salt, iterations, unmarshallRequestContent(request,content)));
    }

    /**
     * HTTP endpoint that pops and returns a value from the top (LIFO) of the namespace
     * list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the popped value formatted for the response content type
     * @throws Exception if the cache pop fails or the namespace secret is invalid
     */
    @GetMapping(value = "/pop/{namespace}", produces = {"application/json","text/plain"})
    @Operation(summary = "Pops and returns a value from the top (FILO) of a namespace",
            description= "Pops and returns a value from the top (FILO) of a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })

    public String getPop(HttpServletRequest request, HttpServletResponse response,
               @PathVariable(name = "namespace") String namespace,
               @RequestParam(required = false, name = "passphrase") String passphrase,
               @RequestParam(required = false, name = "salt") String salt,
               @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,pop (request, response, namespace, passphrase, salt, iterations));
    }

    /**
     * HTTP endpoint that enqueues a value to the start (FIFO) of the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @param content   the request body containing the value to enqueue
     * @return the enqueued value formatted for the response content type
     * @throws Exception if the cache enqueue fails or the namespace secret is invalid
     */
    @PostMapping(value = "/enqueue/{namespace}", consumes = {"text/plain", "text/plain;charset=UTF-8","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Enqueues a value to the start (FIFO) of a namespace",
            description= "Enqueues a value to the start (FIFO) of a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "List value is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "List value is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "List value is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to cache",content = @Content( schema = @Schema(type = "string", example ="value")))

    public String postEnqueue(HttpServletRequest request, HttpServletResponse response,
                    @PathVariable(name = "namespace") String namespace,
                    @RequestParam(required = false, name = "passphrase") String passphrase,
                    @RequestParam(required = false, name = "salt") String salt,
                    @RequestParam(required = false, name = "iterations") String iterations,
                    @RequestBody String content) throws Exception {
        return formatResponseContent(request, response,enqueue (request, response, namespace, passphrase, salt, iterations, unmarshallRequestContent(request,content)));
    }

    /**
     * HTTP endpoint that dequeues and returns a value from the end (FIFO) of the
     * namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the dequeued value formatted for the response content type
     * @throws Exception if the cache dequeue fails or the namespace secret is invalid
     */
    @GetMapping(value = "/dequeue/{namespace}", produces = {"application/json","text/plain"})
    @Operation(summary = "Dequeues and returns a value from the end (FIFO) of a namespace",
            description= "Dequeues and returns a value from the end (FIFO) of a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getDequeue(HttpServletRequest request, HttpServletResponse response,
                   @PathVariable(name = "namespace") String namespace,
                   @RequestParam(required = false, name = "passphrase") String passphrase,
                   @RequestParam(required = false, name = "salt") String salt,
                   @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,dequeue (request, response, namespace, passphrase, salt, iterations));
    }

    /**
     * HTTP endpoint that returns the first value from the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the first list value formatted for the response content type
     * @throws Exception if the cache first fails or the namespace secret is invalid
     */
    @GetMapping(value = "/first/{namespace}", produces = {"application/json","text/plain"})
    @Operation(summary = "Returns the first value from a namespace",
            description= "Returns the first value from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getFirst(HttpServletRequest request, HttpServletResponse response,
                 @PathVariable(name = "namespace") String namespace,
                 @RequestParam(required = false, name = "passphrase") String passphrase,
                 @RequestParam(required = false, name = "salt") String salt,
                 @RequestParam(required = false, name = "iterations") String iterations)throws Exception {
        return formatResponseContent(request, response,first (request, response, namespace, passphrase, salt, iterations));
    }

    /**
     * HTTP endpoint that returns the last value from the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the last list value formatted for the response content type
     * @throws Exception if the cache last fails or the namespace secret is invalid
     */
    @GetMapping(value = "/last/{namespace}", produces = {"application/json","text/plain"})
    @Operation(summary = "Returns the last value from a namespace",
            description= "Returns the last value from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getLast(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response,last (request, response, namespace, passphrase, salt, iterations));
    }

    /**
     * HTTP endpoint that returns the size of the namespace list.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the list size as a string
     * @throws Exception if the cache size call fails or the namespace secret is invalid
     */
    @GetMapping(value = "/size/{namespace}", produces = {"application/json","text/plain"})
    @Operation(summary = "Returns the size from a namespace",
            description= "Returns the size from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "integer", example = "10")), @Content(mediaType = "text/plain", schema = @Schema(type = "integer", example = "10"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public String getSize(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        int size = size (request, response, namespace, passphrase, salt, iterations);
        return String.valueOf(size);
    }

    /**
     * HTTP endpoint that returns the full map (all key-value pairs) from the namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the namespace map as a JSON object
     * @throws Exception if the cache map call fails or the namespace secret is invalid
     */
    @GetMapping(value = "/map/{namespace}", produces = {"application/json"})
    @Operation(operationId = "cacheMap", summary = "Returns the full map from a namespace",
            description= "Returns the full map from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "{\"key\":\"value\"}")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public Map<String,String> getMap(HttpServletRequest request, HttpServletResponse response,
               @PathVariable(name = "namespace") String namespace,
               @RequestParam(required = false, name = "passphrase") String passphrase,
               @RequestParam(required = false, name = "salt") String salt,
               @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return map (request, response, namespace, passphrase, salt, iterations);
    }

    /**
     * HTTP endpoint that returns the full list from the namespace.
     *
     * @param request   the HTTP servlet request (used to read secure headers)
     * @param response  the HTTP servlet response (used to set cache response headers)
     * @param namespace the cache namespace path variable
     * @param passphrase optional query passphrase (overridden by header if present)
     * @param salt      optional query salt (overridden by header if present)
     * @param iterations optional query iterations count (overridden by header if present)
     * @return the namespace list as a JSON array
     * @throws Exception if the cache list call fails or the namespace secret is invalid
     */
    @GetMapping(value = "/list/{namespace}", produces = { "application/json"})
    @Operation(operationId = "cacheList", summary = "Returns the full list from a namespace",
            description= "Returns the full list from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "[\"value\"]")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public List<String> getList(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return list (request, response, namespace, passphrase, salt, iterations);
    }

    /**
     * Cache namespace settings selected from the HTTP request.
     *
     * @param namespace namespace supplied by the caller
     * @param passphrase passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     */
    private record CacheRequest(String namespace, String passphrase, String salt, String iterations) {}

    /**
     * Resolves the cache namespace and encryption settings, giving each message header precedence over
     * its corresponding argument.
     *
     * @param request incoming HTTP request
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the parameters for the cache service call
     */
    private CacheRequest cacheRequest(HttpServletRequest request, String namespace, String secret, String salt, String iterations) {
        return new CacheRequest(headerOrParameter(request, CACHE_NAMESPACE, namespace),
                headerOrParameter(request, ENCRYPTION_PASSPHRASE, secret),
                headerOrParameter(request, ENCRYPTION_SALT, salt),
                headerOrParameter(request, ENCRYPTION_ITERATIONS, iterations));
    }

    /**
     * Stores a map entry with the selected expiry and maximum idle time.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param key map entry key
     * @param value value to store
     * @param ttl entry lifetime in seconds
     * @param idle maximum idle time in seconds
     * @return the value supplied by the caller
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object put (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key, Object value, String ttl, String idle) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, CACHE_KEY, key);
        String selectedTtl = headerOrParameter(request, CACHE_TTL, ttl);
        String selectedIdle = headerOrParameter(request, CACHE_IDLE, idle);
        return withRequestContext(response, getHeaders(request), () -> {
            cacheService.put(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(),
                    selectedKey, storedValue(value), selectedTtl, selectedIdle);
            return value;
        });
    }

    /**
     * Reads a map entry by key.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param key map entry key
     * @return the cached value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object get (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, CACHE_KEY, key);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.get(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), selectedKey)));
    }

    /**
     * Removes a map entry by key.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param key map entry key
     * @return the previous value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object remove (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, CACHE_KEY, key);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.remove(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), selectedKey)));
    }

    /**
     * Evicts a map entry from the namespace cache.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param key map entry key
     * @return the value read before eviction
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object evict (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, CACHE_KEY, key);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.evict(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), selectedKey)));
    }

    /**
     * Clears both the map and the list in the selected namespace.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @throws Exception if namespace access or the cache operation fails
     */
    protected void clear (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        withRequestContext(response, getHeaders(request), () -> {
            cacheService.clear(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations());
            return null;
        });
    }

    /**
     * Inserts a value at the selected list index.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param value value to store
     * @param index zero-based list index
     * @return the inserted value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object add (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, Object value, int index) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        int selectedIndex = Integer.parseInt(headerOrParameter(request, CACHE_INDEX, String.valueOf(index)));
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.add(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), storedValue(value), selectedIndex)));
    }

    /**
     * Reads the list entry at the selected index.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param index zero-based list index
     * @return the indexed value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object get (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, int index) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        int selectedIndex = Integer.parseInt(headerOrParameter(request, CACHE_INDEX, String.valueOf(index)));
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.get(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), selectedIndex)));
    }

    /**
     * Removes the list entry at the selected index.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param index zero-based list index
     * @return the removed value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object remove (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, int index) throws Exception  {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        int selectedIndex = Integer.parseInt(headerOrParameter(request, CACHE_INDEX, String.valueOf(index)));
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.remove(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), selectedIndex)));
    }

    /**
     * Pushes a value onto the tail of the namespace list.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param value value to store
     * @return the pushed value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object push (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, Object value) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.push(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), storedValue(value))));
    }

    /**
     * Pops the last value from the namespace list.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @return the removed tail value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object pop (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.pop(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations())));
    }

    /**
     * Appends a value to the namespace queue.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @param value value to store
     * @return the enqueued value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object enqueue (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, Object value) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.enqueue(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations(), storedValue(value))));
    }

    /**
     * Removes the head of the namespace queue.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @return the dequeued value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object dequeue (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.dequeue(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations())));
    }

    /**
     * Reads the first entry in the namespace list.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @return the head value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object first (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.first(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations())));
    }

    /**
     * Reads the last entry in the namespace list.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @return the tail value
     * @throws Exception if namespace access or the cache operation fails
     */
    protected Object last (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(cacheService.last(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations())));
    }

    /**
     * Counts the entries in the namespace list.
     *
     * @param request request carrying optional cache header overrides
     * @param response response that receives the operation headers
     * @param namespace cache namespace
     * @param secret namespace passphrase
     * @param salt salt for namespace and key digests
     * @param iterations digest iteration count
     * @return the list length
     * @throws Exception if namespace access or the cache operation fails
     */
    protected int size (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> cacheService.size(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations()));
    }

    /**
     * Reads all key-value entries in the resolved cache namespace.
     *
     * @param request incoming HTTP request
     * @param response HTTP response to receive the operation headers
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the entries keyed by cache key
     * @throws Exception if namespace access or the cache read fails
     */
    protected Map<String,String> map (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> cacheService.map(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations()));
    }

    /**
     * Reads the ordered list in the resolved cache namespace.
     *
     * @param request incoming HTTP request
     * @param response HTTP response to receive the operation headers
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the list of cached values in namespace order
     * @throws Exception if namespace access or the cache read fails
     */
    protected List<String> list (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var cache = cacheRequest(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> cacheService.list(cache.namespace(), cache.passphrase(), cache.salt(), cache.iterations()));
    }
}
