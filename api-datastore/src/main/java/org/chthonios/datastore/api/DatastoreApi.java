package org.chthonios.datastore.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.datastore.service.DatastoreService;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static org.chthonios.core.conf.Properties.DATASTORE_QUEUE_URI;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.AUDIENCE_DATASTORE;
import static org.chthonios.core.conf.Properties.DATASTORE_API_PATH;

/**
 * HTTP endpoints for the {@link DatastoreService}.
 *
 * @since 1.0.0
 */

@Tag(name = "Datastore Service", description = "This project contains a simple key-value datastore service.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@SecurityRequirements
@RestController()
@RequestMapping(DATASTORE_API_PATH)

public class DatastoreApi extends AbstractMessageApi {

    private final Datastore sdk;

    /** {@inheritDoc} */
    @Override
    protected Datastore getSdk() {
        return sdk;
    }

    @Value(DATASTORE_QUEUE_URI)
    private String consumerUri;

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    private final DatastoreService datastore;

    @Value(AUDIENCE_DATASTORE)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    /**
     * Creates the datastore controller with its REST service and base-path message binding.
     *
     * @param datastore service for the REST operations
     * @param sdk SDK for the base-path POST
     */
    public DatastoreApi(DatastoreService datastore, Datastore sdk) {
        this.sdk = sdk;
        this.datastore = datastore;
    }

    @PostMapping(value = "/put/{namespace}/{key}", consumes = {"text/plain", "text/plain;charset=UTF-8", "application/json"}, produces = {"application/json","text/plain"})
    @Operation(operationId = "datastorePut", summary = "Puts a key value pair in a namespace",
            description= "Stores a key value pair for a namespace (optionally secured with a secret), for a given time-to-live (ttl)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "key", description = "The key of the value to put", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = DATASTORE_KEY, description = "The key of the value to put", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "value to add",content = @Content( schema = @Schema(type = "string", example ="value")))

    /**
     * HTTP endpoint that stores a value under a given namespace and key in the datastore.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace, key, and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace to use
     * @param key        the key under which the value will be stored
     * @param passphrase the optional passphrase to secure the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @param content    the plain-text value to store
     * @return the stored value, formatted according to the request {@code Accept} header
     * @throws Exception if namespace access is denied, the key is blank, or the datastore operation fails
     */
    public Object postPut(HttpServletRequest request, HttpServletResponse response,
                @PathVariable(name = "namespace") String namespace,
                @PathVariable(name = "key") String key,
                @RequestParam(required = false, name = "passphrase") String passphrase,
                @RequestParam(required = false, name = "salt") String salt,
                @RequestParam(required = false, name = "iterations") String iterations,
                @RequestBody String content) throws Exception {
        return formatResponseContent(request, response, put (request, response, namespace, passphrase, salt, iterations, key,  unmarshallRequestContent(request,content)));
    }

    @GetMapping(value = "/get/{namespace}/{key}", produces = {"application/json","text/plain"})
    @Operation(operationId = "datastoreGet", summary = "Gets a key value pair from a namespace",
            description= "Gets a key value pair for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "key", description = "The key of the value to get", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = DATASTORE_KEY, description = "The key of the value to get", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
    })
    /**
     * HTTP endpoint that retrieves a value by namespace and key from the datastore.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace, key, and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace to query
     * @param key        the key whose value will be retrieved
     * @param passphrase the optional passphrase to access the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @return the stored value, or an empty string if the key does not exist
     * @throws Exception if namespace access is denied or the datastore operation fails
     */
    public Object getGetMap(HttpServletRequest request, HttpServletResponse response,
                  @PathVariable(name = "namespace") String namespace,
                  @PathVariable(name = "key") String key,
                  @RequestParam(required = false, name = "passphrase") String passphrase,
                  @RequestParam(required = false, name = "salt") String salt,
                  @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response, get(request, response, namespace, passphrase, salt, iterations, key));

    }

    @GetMapping(value = "/remove/{namespace}/{key}", produces = {"application/json","text/plain"})
    @Operation(operationId = "datastoreRemove", summary = "Removes (and returns) a key value pair from a namespace",
            description= "Removes (and returns) a key value pair for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "value")), @Content(mediaType = "text/plain", schema = @Schema(example = "value"))}),
            @ApiResponse(responseCode = "400", description = "Cache key is empty or null.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache key is empty or null.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache key is empty or null."))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "key", description = "The key of the value to remove", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = DATASTORE_KEY, description = "The key of the value to remove", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "key")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
    })
    /**
     * HTTP endpoint that removes and returns a value by namespace and key from the datastore.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace, key, and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace to use
     * @param key        the key of the entry to remove
     * @param passphrase the optional passphrase to access the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @return the value that was removed, or an empty string if the key did not exist
     * @throws Exception if namespace access is denied or the datastore operation fails
     */
    public String getRemove(HttpServletRequest request, HttpServletResponse response,
                  @PathVariable(name = "namespace") String namespace,
                  @PathVariable(name = "key") String key,
                  @RequestParam(required = false, name = "passphrase") String passphrase,
                  @RequestParam(required = false, name = "salt") String salt,
                  @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response, remove(request, response, namespace, passphrase, salt, iterations, key));
    }

    @GetMapping(value = "/clear/{namespace}", produces = {"application/json","text/plain"})
    @Operation(operationId = "datastoreClear", summary = "Clears all key value pairs from a namespace",
            description= "Clears all key value pairs for a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The namespace is empty", content = @Content),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
    })

    /**
     * HTTP endpoint that clears all key-value pairs from a namespace.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace to clear
     * @param passphrase the optional passphrase to access the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @throws Exception if namespace access is denied or the datastore operation fails
     */
    public void getClear(HttpServletRequest request, HttpServletResponse response,
                 @PathVariable(name = "namespace") String namespace,
                 @RequestParam(required = false, name = "passphrase") String passphrase,
                 @RequestParam(required = false, name = "salt") String salt,
                 @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        clear(request, response, namespace, passphrase, salt, iterations);
    }

    @GetMapping(value = "/map/{namespace}", produces = {"application/json", "text/plain"})
    @Operation(operationId = "datastoreMap", summary = "Returns the full map from a namespace",
            description= "Returns the full map from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "{\"key\":\"value\"}"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
    })
    /**
     * HTTP endpoint that returns all key-value pairs in a namespace as a JSON map.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace to read
     * @param passphrase the optional passphrase to access the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @return all key-value pairs in the namespace serialised as a JSON object, or plain text
     * @throws Exception if namespace access is denied or the datastore operation fails
     */
    public String getMap(HttpServletRequest request, HttpServletResponse response,
               @PathVariable(name = "namespace") String namespace,
               @RequestParam(required = false, name = "passphrase") String passphrase,
               @RequestParam(required = false, name = "salt") String salt,
               @RequestParam(required = false, name = "iterations") String iterations) throws Exception {
        return formatResponseContent(request, response, map (request, response, namespace, passphrase, salt, iterations));
    }

    @GetMapping(value = "/sequence/{namespace}/{type}", produces = {"application/json","text/plain"})
    @Operation(summary = "Returns the next value in a sequence from a namespace",
            description= "Returns the next value in a sequence from a namespace (optionally secured with a passphrase)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string", example = "timeless-impressionism-0")), @Content(mediaType = "text/plain", schema = @Schema(type = "string", example = "timeless-impressionism-0"))}),
            @ApiResponse(responseCode = "400", description = "The sequence type is unknown.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-namespace")),
            @Parameter(name = "type", description = "The type of sequence", in = ParameterIn.PATH, schema = @Schema(type = "string", allowableValues = {"numeric", "base64", "base48"}, defaultValue = "numeric")),
            @Parameter(name = "passphrase", description = "The passphrase to secure namespace content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "salt", description = "The salt to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = "iterations", description = "The iterations to secure reserved namespace (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example = "3")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to secure namespace content (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The iterations to secure reserved namespace (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "5")),
            @Parameter(name = DATASTORE_SEQUENCE_MNEMONIC, description = "Add a mnemonic word-pair as sequence prefix", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "false")),
            @Parameter(name = DATASTORE_SEQUENCE_MNEMONIC_RANDOM, description = "Randomise the mnemonic word-pair", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "false")),
    })
    /**
     * HTTP endpoint that returns the next value in the named namespace sequence.
     *
     * @param request    the incoming HTTP request; headers take precedence over query parameters for
     *                   namespace, sequence type, and encryption credentials
     * @param response   the HTTP response to which status headers are written
     * @param namespace  the datastore namespace that owns the sequence
     * @param passphrase the optional passphrase to access the namespace (query parameter; header takes precedence)
     * @param salt       the optional salt for the namespace passphrase (query parameter; header takes precedence)
     * @param iterations the optional iteration count for the namespace passphrase (query parameter; header takes precedence)
     * @param mnemonic   {@code "true"} to prepend a mnemonic word-pair to the sequence value
     * @param randomise  {@code "true"} to randomise the mnemonic word-pair rather than deriving it from the sequence
     * @param type       the sequence type: {@code numeric}, {@code base64}, or {@code base48}
     * @return the next sequence value, optionally prefixed with a mnemonic
     * @throws Exception if namespace access is denied, the sequence type is invalid, or the datastore operation fails
     */
    public String getSequence(HttpServletRequest request, HttpServletResponse response,
                    @PathVariable(name = "namespace") String namespace,
                    @RequestParam(required = false, name = "passphrase") String passphrase,
                    @RequestParam(required = false, name = "salt") String salt,
                    @RequestParam(required = false, name = "iterations") String iterations,
                    @Parameter(description = "Add a mnemonic word-pair as sequence prefix") @RequestParam(required = false, name = "mnemonic") String mnemonic,
                    @Parameter(description = "Randomise the mnemonic word-pair") @RequestParam(required = false, name = "randomise") String randomise,
                    @PathVariable(name = "type") String type) throws Exception {
        return formatResponseContent(request, response, sequence (request, response, namespace, passphrase, salt, iterations, type, mnemonic, randomise));
    }

    @GetMapping(value = "/random/mnemonic", produces = {"application/json","text/plain"})
    @Operation(summary = "Returns a random two-word mnemonic.",
            description= "Returns a random two-word mnemonic.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "{\"key\":\"value\"}"))}),
            @ApiResponse(responseCode = "401", description = "Cache namespace secret is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Cache namespace secret is invalid.")), @Content(mediaType = "text/plain", schema = @Schema(example = "Cache namespace secret is invalid."))}),
    } )

    @Parameters({
               @Parameter(name = DATASTORE_SEQUENCE_MNEMONIC_SALT, description = "Optional salt (deterministic) for the mnemonic", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "false")),
    })
    /**
     * HTTP endpoint that returns a random two-word mnemonic, optionally deterministic when a salt is provided.
     *
     * @param request  the incoming HTTP request; the {@code x-chth-datastore-sequence-mnemonic-salt} header
     *                 takes precedence over the {@code salt} query parameter
     * @param response the HTTP response to which status headers are written
     * @param salt     an optional salt value to produce a deterministic mnemonic; when {@code null} the mnemonic
     *                 is generated randomly
     * @return a two-word hyphen-separated mnemonic string (e.g. {@code happy-tiger})
     * @throws Exception if the datastore operation fails
     */
    public String getMnemonic(HttpServletRequest request, HttpServletResponse response, @Parameter(description = "Makes the same salt return the same mnemonic") @RequestParam(required = false, name = "salt") String salt) throws Exception {
        return formatResponseContent(request, response, mnemonic (request, response,salt));
    }

    /**
     * Datastore namespace settings selected from the HTTP request.
     *
     * @param name namespace supplied by the caller
     * @param passphrase passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     */
    private record Namespace(String name, String passphrase, String salt, String iterations) {}

    /**
     * Resolves datastore namespace credentials from request headers, falling back to the supplied
     * arguments.
     *
     * @param request incoming HTTP request
     * @param namespace namespace supplied by the caller
     * @param secret passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the settings to pass to the datastore service
     */
    private Namespace resolveNamespace(HttpServletRequest request, String namespace, String secret, String salt, String iterations) {
        return new Namespace(headerOrParameter(request, DATASTORE_NAMESPACE, namespace),
                headerOrParameter(request, ENCRYPTION_PASSPHRASE, secret),
                headerOrParameter(request, ENCRYPTION_SALT, salt),
                headerOrParameter(request, ENCRYPTION_ITERATIONS, iterations));
    }

    /**
     * Delegates a put operation to the {@link DatastoreService}, preferring
     * request headers over the supplied method arguments for namespace, key, and encryption credentials.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the datastore namespace (overridden by {@code x-chth-datastore-namespace} header)
     * @param secret     the passphrase for the namespace (overridden by {@code x-chth-encryption-passphrase} header)
     * @param salt       the encryption salt (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the iteration count (overridden by {@code x-chth-encryption-iterations} header)
     * @param key        the datastore key (overridden by {@code x-chth-datastore-key} header)
     * @param value      the value to store
     * @return the stored value
     * @throws Exception if the datastore service returns an error
     */
    public Object put (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key, Object value) throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, DATASTORE_KEY, key);
        return withRequestContext(response, getHeaders(request), () -> {
            datastore.put(ns.name(), ns.passphrase(), ns.salt(), ns.iterations(), selectedKey, storedValue(value));
            return value;
        });
    }

    /**
     * Delegates a get operation to the {@link DatastoreService}, preferring
     * request headers over the supplied method arguments for namespace, key, and encryption credentials.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the datastore namespace (overridden by {@code x-chth-datastore-namespace} header)
     * @param secret     the passphrase for the namespace (overridden by {@code x-chth-encryption-passphrase} header)
     * @param salt       the encryption salt (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the iteration count (overridden by {@code x-chth-encryption-iterations} header)
     * @param key        the datastore key (overridden by {@code x-chth-datastore-key} header)
     * @return the stored value, or an empty string if the key does not exist
     * @throws Exception if the datastore service returns an error
     */
    protected Object get (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key)throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, DATASTORE_KEY, key);
        return withRequestContext(response, getHeaders(request),
                () -> responseValue(datastore.get(ns.name(), ns.passphrase(), ns.salt(), ns.iterations(), selectedKey)));
    }

    /**
     * Delegates a remove operation to the {@link DatastoreService}, preferring
     * request headers over the supplied method arguments for namespace, key, and encryption credentials.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the datastore namespace (overridden by {@code x-chth-datastore-namespace} header)
     * @param secret     the passphrase for the namespace (overridden by {@code x-chth-encryption-passphrase} header)
     * @param salt       the encryption salt (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the iteration count (overridden by {@code x-chth-encryption-iterations} header)
     * @param key        the datastore key (overridden by {@code x-chth-datastore-key} header)
     * @return the removed value, or an empty string if the key did not exist
     * @throws Exception if the datastore service returns an error
     */
    protected String remove (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String key) throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        String selectedKey = headerOrParameter(request, DATASTORE_KEY, key);
        return withRequestContext(response, getHeaders(request),
                () -> datastore.remove(ns.name(), ns.passphrase(), ns.salt(), ns.iterations(), selectedKey));
    }

    /**
     * Delegates a clear operation to the {@link DatastoreService}, preferring
     * request headers over the supplied method arguments for namespace and encryption credentials.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the datastore namespace to clear (overridden by {@code x-chth-datastore-namespace} header)
     * @param secret     the passphrase for the namespace (overridden by {@code x-chth-encryption-passphrase} header)
     * @param salt       the encryption salt (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the iteration count (overridden by {@code x-chth-encryption-iterations} header)
     * @throws Exception if the datastore service returns an error
     */
    protected void clear (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        withRequestContext(response, getHeaders(request), () -> {
            datastore.clear(ns.name(), ns.passphrase(), ns.salt(), ns.iterations());
            return null;
        });
    }

    /**
     * Delegates a map operation to the {@link DatastoreService}, preferring
     * request headers over the supplied method arguments for namespace and encryption credentials.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the datastore namespace to read (overridden by {@code x-chth-datastore-namespace} header)
     * @param secret     the passphrase for the namespace (overridden by {@code x-chth-encryption-passphrase} header)
     * @param salt       the encryption salt (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the iteration count (overridden by {@code x-chth-encryption-iterations} header)
     * @return all key-value pairs in the namespace
     * @throws Exception if the datastore service returns an error
     */
    protected Map<String,Object> map (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations) throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> datastore.map(ns.name(), ns.passphrase(), ns.salt(), ns.iterations()));
    }

    /**
     * Delegates a sequence increment operation to the {@link DatastoreService},
     * preferring request headers over the supplied method arguments for all parameters.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which operation headers are applied
     * @param namespace  the namespace that owns the sequence (overridden by header)
     * @param secret     the passphrase for the namespace (overridden by header)
     * @param salt       the encryption salt (overridden by header)
     * @param iterations the iteration count (overridden by header)
     * @param type       the sequence type: {@code numeric}, {@code base64}, or {@code base48} (overridden by header)
     * @param mnemonic   {@code "true"} to prepend a mnemonic word-pair (overridden by header)
     * @param randomise  {@code "true"} to randomise the mnemonic (overridden by header)
     * @return the next sequence value, optionally prefixed with a mnemonic
     * @throws Exception if the datastore service returns an error
     */
    protected String sequence (HttpServletRequest request, HttpServletResponse response, String namespace, String secret, String salt, String iterations, String type, String mnemonic, String randomise) throws Exception {
        var ns = resolveNamespace(request, namespace, secret, salt, iterations);
        String sequenceType = headerOrParameter(request, DATASTORE_SEQUENCE_TYPE, type);
        String mnemonicFlag = headerOrParameter(request, DATASTORE_SEQUENCE_MNEMONIC, mnemonic);
        String randomFlag = headerOrParameter(request, DATASTORE_SEQUENCE_MNEMONIC_RANDOM, randomise);
        return withRequestContext(response, getHeaders(request),
                () -> datastore.increment(ns.name(), ns.passphrase(), ns.salt(), ns.iterations(),
                        sequenceType, mnemonicFlag, Boolean.parseBoolean(randomFlag)));
    }

    /**
     * Delegates a mnemonic generation request to the {@link DatastoreService},
     * preferring the {@code x-chth-datastore-sequence-mnemonic-salt} header over the supplied salt argument.
     *
     * @param request  the HTTP request whose headers are inspected for overrides
     * @param response the HTTP response to which operation headers are applied
     * @param salt     an optional salt for deterministic mnemonic generation (overridden by header); when
     *                 {@code null} the mnemonic is generated randomly
     * @return a two-word hyphen-separated mnemonic string
     * @throws Exception if the datastore service returns an error
     */
    protected String mnemonic (HttpServletRequest request, HttpServletResponse response, String salt) throws Exception {
        String mnemonicSalt = headerOrParameter(request, DATASTORE_SEQUENCE_MNEMONIC_SALT, salt);
        return withRequestContext(response, getHeaders(request),
                () -> datastore.mnemonic(mnemonicSalt));
    }

}
