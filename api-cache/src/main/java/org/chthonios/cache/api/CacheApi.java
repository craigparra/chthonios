package org.chthonios.cache.api;

import org.chthonios.core.api.AbstractApi;
import org.chthonios.cache.sdk.Cache;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.AUDIENCE_CACHE;
import static org.chthonios.core.conf.Properties.CACHE_API_PATH;

/**
 * API (http protocol-bridge) for the {@link org.chthonios.cache.bus.CacheRoutes}.
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info (title = "Chthonios"))
@Tag(name = "Cache Service", description = "This project contains a simple distributed cache service, with both map and list (queue & stack) sematics.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url= "https://github.com/craigparra/cthoniosservice-cache/-/blob/main/README.md"))
@RestController()
@RequestMapping(CACHE_API_PATH)
public class CacheApi extends AbstractApi {

    Logger logger = LoggerFactory.getLogger(CacheApi.class);

    @Value(AUDIENCE_CACHE)
    private String audience;

    @Override
    protected String getAudience() {
        return audience;
    }

    @Autowired Cache cache;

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
    @Operation(summary = "Puts a key value pair in a namespace",
            description= "Stores a key value pair for a namespace (optionally secured with a secret), for a given time-to-live (ttl)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content ={@Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content ={@Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content ={@Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
    @Operation(summary = "Gets a key value pair from a namespace",
            description= "Gets a key value pair for a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
    @Operation(summary = "Removes (and returns) a key value pair from a namespace",
            description= "Removes (and returns) a key value pair for a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Evicts (and returns) a key value pair for a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
    @Operation(summary = "Clears all key value pairs from a namespace",
            description= "Clears all key value pairs for a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to clear", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
    @Operation(summary = "Adds a value by index to a namespace",
            description= "Adds a value by index to a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "List value is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "index", description = "The index of the value to add", in = ParameterIn.PATH, schema = @Schema(type = "int", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to add", in = ParameterIn.HEADER, schema = @Schema(type = "int", example ="10")),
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
    @Operation(summary = "Gets a value by index to a namespace",
            description= "Gets a value by index to a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "index", description = "The index of the value to get", in = ParameterIn.PATH, schema = @Schema(type = "int", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to get", in = ParameterIn.HEADER, schema = @Schema(type = "int", example ="10")),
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
    @Operation(summary = "Removes a value by index to a namespace",
            description= "Removes a value by index to a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "index", description = "The index of the value to remove", in = ParameterIn.PATH, schema = @Schema(type = "int", example ="10")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = CACHE_INDEX, description = "The index of the value to remove", in = ParameterIn.HEADER, schema = @Schema(type = "int", example ="10")),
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
            description= "Pushes a value to the top (FILO) of a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "List value is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Pops and returns a value from the top (FILO) of a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Enqueues a value to the start (FIFO) of a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "400", description = "List value is empty or null.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null.")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Dequeues and returns a value from the end (FIFO) of a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Returns the first value from a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Returns the last value from a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "value")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
            description= "Returns the size from a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain,text/plain;charset=UTF-8", schema = @Schema(example = "10")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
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
    @Operation(summary = "Returns the full map from a namespace",
            description= "Returns the full map from a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "{\"key\":\"value\"}")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public Map<String,Object> getMap(HttpServletRequest request, HttpServletResponse response,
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
    @Operation(summary = "Returns the full list from a namespace",
            description= "Returns the full list from a namespace (optionally secured with a secret)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "{\"value\"}")) }),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid.")) }),
            } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace to reserve", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            })
    public List<Object> getList(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return list (request, response, namespace, passphrase, salt, iterations);
    }

    /**
     * Delegates a put operation to the {@link Cache} SDK, honouring secure request headers
     * over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by the {@code CACHE_NAMESPACE}
     *                   request header if present
     * @param secret     the passphrase; overridden by the {@code ENCRYPTION_PASSPHRASE}
     *                   header if present
     * @param salt       the salt; overridden by the {@code ENCRYPTION_SALT} header if
     *                   present
     * @param iterations the iterations count; overridden by the
     *                   {@code ENCRYPTION_ITERATIONS} header if present
     * @param key        the cache key; overridden by the {@code CACHE_KEY} header if
     *                   present
     * @param value      the value to store
     * @param ttl        time-to-live in seconds; overridden by the {@code CACHE_TTL}
     *                   header if present
     * @param idle       max idle time in seconds; overridden by the {@code CACHE_IDLE}
     *                   header if present
     * @return the stored body returned by the SDK
     * @throws Exception if the cache put fails
     */
    protected Object put (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key, Object value, String ttl, String idle) throws Exception {
        return withRequestContext(response, cache.put (
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_KEY) != null ? request.getHeader(CACHE_KEY) : key,
                value,
                request.getHeader(CACHE_TTL) != null ? request.getHeader(CACHE_TTL) : ttl,
                request.getHeader(CACHE_IDLE) != null ? request.getHeader(CACHE_IDLE) : idle,
                false
        )).getBody();
    }

    /**
     * Delegates a get-by-key operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param key        the cache key; overridden by the {@code CACHE_KEY} header if
     *                   present
     * @return the retrieved body returned by the SDK
     * @throws Exception if the cache get fails
     */
    protected Object get (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, String key) throws Exception {
        return withRequestContext(response, cache.get (
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_KEY) != null ? request.getHeader(CACHE_KEY) : key
        )).getBody();
    }

    /**
     * Delegates a remove-by-key operation to the {@link Cache} SDK, honouring secure
     * request headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param key        the cache key; overridden by the {@code CACHE_KEY} header if
     *                   present
     * @return the removed body returned by the SDK
     * @throws Exception if the cache remove fails
     */
    protected Object remove (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, String key) throws Exception {
        return withRequestContext(response, cache.remove (
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_KEY) != null ? request.getHeader(CACHE_KEY) : key
        )).getBody();
    }

    /**
     * Delegates an evict-by-key operation to the {@link Cache} SDK, honouring secure
     * request headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param key        the cache key; overridden by the {@code CACHE_KEY} header if
     *                   present
     * @return the evicted body returned by the SDK
     * @throws Exception if the cache evict fails
     */
    protected Object evict (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, String key) throws Exception {
        return withRequestContext(response, cache.evict(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_KEY) != null ? request.getHeader(CACHE_KEY) : key
        )).getBody();
    }

    /**
     * Delegates a clear operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @throws Exception if the cache clear fails
     */
    protected void clear (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        withRequestContext(response, cache.clear(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations
        )).getBody();
    }

    /**
     * Delegates an add-by-index operation to the {@link Cache} SDK, honouring secure
     * request headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param value      the value to insert
     * @param index      the list index; overridden by the {@code CACHE_INDEX} header if
     *                   present
     * @return the added body returned by the SDK
     * @throws Exception if the cache add fails
     */
    protected Object add (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, Object value, int index) throws Exception {
        return withRequestContext(response, cache.add(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                value,
                request.getHeader(CACHE_INDEX) != null ? Integer.parseInt(request.getHeader(CACHE_INDEX)) : index
        )).getBody();
    }

    /**
     * Delegates a get-by-index operation to the {@link Cache} SDK, honouring secure
     * request headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param index      the list index; overridden by the {@code CACHE_INDEX} header if
     *                   present
     * @return the body at the given index returned by the SDK
     * @throws Exception if the cache get fails
     */
    protected Object get (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, int index) throws Exception {
        return withRequestContext(response, cache.get(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_INDEX) != null ? Integer.parseInt(request.getHeader(CACHE_INDEX)) : index
        )).getBody();
    }

    /**
     * Delegates a remove-by-index operation to the {@link Cache} SDK, honouring secure
     * request headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param index      the list index; overridden by the {@code CACHE_INDEX} header if
     *                   present
     * @return the removed body returned by the SDK
     * @throws Exception if the cache remove fails
     */
    protected Object remove (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, int index) throws Exception  {
        return withRequestContext(response, cache.remove(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                request.getHeader(CACHE_INDEX) != null ? Integer.parseInt(request.getHeader(CACHE_INDEX)) : index
        )).getBody();
    }

    /**
     * Delegates a push operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param value      the value to push
     * @return the pushed body returned by the SDK
     * @throws Exception if the cache push fails
     */
    protected Object push (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations, Object value) throws Exception {
        return withRequestContext(response, cache.push(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                value
        )).getBody();
    }

    /**
     * Delegates a pop operation to the {@link Cache} SDK, honouring secure request headers
     * over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the popped body returned by the SDK
     * @throws Exception if the cache pop fails
     */
    protected Object pop (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.pop(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations
        )).getBody();
    }

    /**
     * Delegates an enqueue operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @param value      the value to enqueue
     * @return the enqueued body returned by the SDK
     * @throws Exception if the cache enqueue fails
     */
    protected Object enqueue (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, Object value) throws Exception {
        return withRequestContext(response, cache.enqueue(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                value
        )).getBody();
    }

    /**
     * Delegates a dequeue operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the dequeued body returned by the SDK
     * @throws Exception if the cache dequeue fails
     */
    protected Object dequeue (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.dequeue(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations
        )).getBody();
    }

    /**
     * Delegates a first operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the first body returned by the SDK
     * @throws Exception if the cache first call fails
     */
    protected Object first (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.first(
                request.getHeader(CACHE_NAMESPACE) != null ? request.getHeader(CACHE_NAMESPACE) : namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : secret,
                request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations
        )).getBody();
    }

    /**
     * Delegates a last operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the last body returned by the SDK
     * @throws Exception if the cache last call fails
     */
    protected Object last (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.last(
                request.getHeader(CACHE_NAMESPACE) != null? request.getHeader(CACHE_NAMESPACE):namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null? request.getHeader(ENCRYPTION_PASSPHRASE):secret,
                request.getHeader(ENCRYPTION_SALT) != null? request.getHeader(ENCRYPTION_SALT):salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null? request.getHeader(ENCRYPTION_ITERATIONS) :iterations
        )).getBody();
    }

    /**
     * Delegates a size operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the list size as an int
     * @throws Exception if the cache size call fails
     */
    protected int size (HttpServletRequest request, HttpServletResponse response,  String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.size(
                request.getHeader(CACHE_NAMESPACE) != null? request.getHeader(CACHE_NAMESPACE):namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null? request.getHeader(ENCRYPTION_PASSPHRASE):secret,
                request.getHeader(ENCRYPTION_SALT) != null? request.getHeader(ENCRYPTION_SALT):salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null? request.getHeader(ENCRYPTION_ITERATIONS) :iterations
        )).getBody();
    }

    /**
     * Delegates a map operation to the {@link Cache} SDK, honouring secure request headers
     * over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the full namespace map returned by the SDK
     * @throws Exception if the cache map call fails
     */
    protected Map<String,Object> map (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.map(
                request.getHeader(CACHE_NAMESPACE) != null? request.getHeader(CACHE_NAMESPACE):namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null? request.getHeader(ENCRYPTION_PASSPHRASE):secret,
                request.getHeader(ENCRYPTION_SALT) != null? request.getHeader(ENCRYPTION_SALT):salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null? request.getHeader(ENCRYPTION_ITERATIONS) :iterations
        )).getBody();
    }

    /**
     * Delegates a list operation to the {@link Cache} SDK, honouring secure request
     * headers over query-parameter values.
     *
     * @param request    the HTTP servlet request (used to read secure headers)
     * @param response   the HTTP servlet response (used to set cache response headers)
     * @param namespace  the cache namespace; overridden by header if present
     * @param secret     the passphrase; overridden by header if present
     * @param salt       the salt; overridden by header if present
     * @param iterations the iterations count; overridden by header if present
     * @return the full namespace list returned by the SDK
     * @throws Exception if the cache list call fails
     */
    protected List<Object> list (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        return withRequestContext(response, cache.list(
                request.getHeader(CACHE_NAMESPACE) != null? request.getHeader(CACHE_NAMESPACE):namespace,
                request.getHeader(ENCRYPTION_PASSPHRASE) != null? request.getHeader(ENCRYPTION_PASSPHRASE):secret,
                request.getHeader(ENCRYPTION_SALT) != null? request.getHeader(ENCRYPTION_SALT):salt,
                request.getHeader(ENCRYPTION_ITERATIONS) != null? request.getHeader(ENCRYPTION_ITERATIONS) :iterations
        )).getBody();
    }

}
