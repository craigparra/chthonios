package org.chthonios.encryption.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.beans.factory.annotation.Value;
import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.encryption.sdk.Encryption;
import org.chthonios.encryption.service.EncryptionService;
import org.jasypt.exceptions.EncryptionOperationNotPossibleException;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.ENCRYPTION_QUEUE_URI;
import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.ENCRYPTION_API_PATH;

/**
 * HTTP endpoints for the {@link EncryptionService}.
 *
 * @since 1.0.0
 */
@Tag(name = "Encryption Service", description = "This API contains a simple encryption (encrypt, decrypt and digest) service.", externalDocs = @ExternalDocumentation( description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@SecurityRequirements
@RestController()
@RequestMapping(ENCRYPTION_API_PATH)
@CrossOrigin
public class EncryptionApi extends AbstractMessageApi {

    @Value(ENCRYPTION_QUEUE_URI)
    private String consumerUri;

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    private final EncryptionService encryptionService;
    private final Encryption encryption;

    /**
     * Creates the encryption controller with its REST service and base-path message binding.
     *
     * @param encryptionService service for the REST operations
     * @param encryption SDK for the base-path POST
     */
    public EncryptionApi(EncryptionService encryptionService, Encryption encryption) {
        this.encryptionService = encryptionService;
        this.encryption = encryption;
    }

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return null;
    }

    /** {@inheritDoc} */
    @Override
    protected Encryption getSdk() {
        return encryption;
    }

    @PostMapping(value = "/encrypt", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Encrypt content",
            description= "Encrypts content using a secret passphrase")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string", example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA==")), @Content(mediaType = "text/plain", schema = @Schema(type = "string", example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA=="))}),
            @ApiResponse(responseCode = "400", description = "The algorithm is unknown.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    } )
    @Parameters({
            @Parameter(name = "passphrase", description = "The passphrase to use to encrypt the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to use to encrypt the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the encrypt", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="PBEWITHHMACSHA1ANDAES_128"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to encrypt",content = @Content( schema = @Schema(type = "string", example ="Encrypt This!")))

    /**
     * HTTP endpoint that encrypts the request body using the supplied passphrase.
     *
     * @param request    the HTTP request; the {@code x-chth-encryption-passphrase} and
     *                   {@code x-chth-encryption-algorithm} headers take precedence over query parameters
     * @param response   the HTTP response to which status headers are written
     * @param content    the plain-text content to encrypt
     * @param passphrase the passphrase used for encryption (query parameter; header takes precedence)
     * @param algorithm  the optional PBE algorithm name (query parameter; header takes precedence)
     * @return the Base64-encoded encrypted value
     * @throws Exception if encryption fails or an unsupported algorithm is requested
     */
    public String postEncrypt(HttpServletRequest request, HttpServletResponse response, @RequestBody String content, @RequestParam(required = false, name = "passphrase") String passphrase, @Parameter(description = "The algorithm to use") @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception {
        return formatResponseContent(request, response, this.encrypt(request, response, formatRequestContent(request, content), passphrase, algorithm));
    }


    @PostMapping(value = "/decrypt", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Decrypt content",
            description= "Decrypts content using a secret passphrase")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string", example = "Decrypt This!")), @Content(mediaType = "text/plain", schema = @Schema(type = "string", example = "Decrypt This!"))}),
            @ApiResponse(responseCode = "400", description = "The algorithm is unknown.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "The passphrase, algorithm or content is wrong.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    } )
    @Parameters({
            @Parameter(name = "passphrase", description = "The passphrase to use to decrypt the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to use to decrypt the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the decrypt", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="PBEWITHHMACSHA1ANDAES_128"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to decrypt",content = @Content( schema = @Schema(type = "string", example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA==")))

    /**
     * HTTP endpoint that decrypts the request body using the supplied passphrase.
     *
     * @param request    the HTTP request; the {@code x-chth-encryption-passphrase} and
     *                   {@code x-chth-encryption-algorithm} headers take precedence over query parameters
     * @param response   the HTTP response to which status headers are written
     * @param content    the Base64-encoded encrypted content to decrypt
     * @param passphrase the passphrase used for decryption (query parameter; header takes precedence)
     * @param algorithm  the optional PBE algorithm name (query parameter; header takes precedence)
     * @return the decrypted plain-text value
     * @throws Exception if decryption fails (e.g. incorrect passphrase) or an unsupported algorithm is requested
     */
    public String  postDecrypt(HttpServletRequest request, HttpServletResponse response, @RequestBody String content, @RequestParam(required = false, name = "passphrase") String passphrase, @Parameter(description = "The algorithm to use") @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception{
        return formatResponseContent(request, response, this.decrypt(request, response, formatRequestContent(request, content), passphrase, algorithm));
    }

    @PostMapping(value = "/digest", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Digest content",
            description= "Digests content using a salt and number of iterations")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string", example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA==")), @Content(mediaType = "text/plain", schema = @Schema(type = "string", example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA=="))}),
            @ApiResponse(responseCode = "400", description = "The algorithm or number of iterations is invalid.", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    } )
    @Parameters({
            @Parameter(name = "salt", description = "The salt to use to digest the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The number of iterations to use to digest the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="5")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to use to digest the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The number of iterations to use to digest the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the digest", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="MD5"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to digest",content = @Content( schema = @Schema(type = "string", example ="Encrypt This!")))

    /**
     * HTTP endpoint that produces a one-way digest of the request body using the supplied salt and iterations.
     *
     * @param request    the HTTP request; the {@code x-chth-encryption-salt}, {@code x-chth-encryption-iterations},
     *                   and {@code x-chth-encryption-algorithm} headers take precedence over query parameters
     * @param response   the HTTP response to which status headers are written
     * @param content    the content to digest
     * @param iterations the number of digest iterations as a string (query parameter; header takes precedence)
     * @param salt       the salt value for the digest (query parameter; header takes precedence)
     * @param algorithm  the optional digest algorithm name (query parameter; header takes precedence)
     * @return the Base64-encoded digest value
     * @throws Exception if the digest fails or an unsupported algorithm is requested
     */
    public String postDigest(HttpServletRequest request, HttpServletResponse response, @RequestBody String content,
                             @RequestParam(required = false, name = "iterations") String iterations,
                             @RequestParam(required = false, name = "salt") String salt, @Parameter(description = "The algorithm to use") @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception {
        return formatResponseContent(request, response, this.digest(request, response, formatRequestContent(request, content), salt, iterations, algorithm));
    }


    @GetMapping(value = {"/algorithms","/algorithms/"}, produces = {"application/json","text/plain"})
    @Operation(operationId = "listAlgorithms", summary = "Returns supported algorithms for encryption and digests.",
            description= "Returns supported algorithms for encryption and digests.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "object", example = "{\"encrypt\":[\"PBEWITHHMACSHA256ANDAES_256\"],\"digest\":[\"SHA-256\"]}"))}),
    } )


    /**
     * HTTP endpoint that returns all supported encryption and digest algorithms.
     *
     * @param request  the HTTP request used for correlation and content negotiation
     * @param response the HTTP response to which status headers are written
     * @return a JSON object with {@code "encrypt"} and {@code "digest"} keys, each containing a list of
     *         supported algorithm names
     * @throws Exception if response formatting fails
     */
    public String getVersions(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return formatResponseContent(request, response, this.algorithms(request, response));
    }

    /**
     * Encrypts the request content using the settings selected from headers and parameters.
     *
     * @param request request carrying optional encryption header overrides
     * @param response response that receives the operation headers
     * @param content plaintext to encrypt
     * @param passphrase password for the cipher
     * @param algorithm requested cipher algorithm
     * @return Base64-encoded ciphertext
     * @throws Exception if encryption fails
     */
    protected String encrypt(HttpServletRequest request, HttpServletResponse response,
                             String content, String passphrase, String algorithm) throws Exception {
        String selectedAlgorithm = headerOrParameter(request, ENCRYPTION_ALGORITHM, algorithm);
        String password = headerOrParameter(request, ENCRYPTION_PASSPHRASE, passphrase);
        return withRequestContext(response, getHeaders(request),
                () -> encryptionService.encrypt(password, selectedAlgorithm, content));
    }

    /**
     * Decrypts the request content using the settings selected from headers and parameters.
     *
     * @param request request carrying optional encryption header overrides
     * @param response response that receives the operation headers
     * @param content Base64-encoded ciphertext
     * @param passphrase password for the cipher
     * @param algorithm requested cipher algorithm
     * @return decrypted plaintext
     * @throws Exception if the ciphertext cannot be decrypted
     */
    protected String decrypt(HttpServletRequest request, HttpServletResponse response,
                             String content, String passphrase, String algorithm) throws Exception {
        String selectedAlgorithm = headerOrParameter(request, ENCRYPTION_ALGORITHM, algorithm);
        String password = headerOrParameter(request, ENCRYPTION_PASSPHRASE, passphrase);
        return withRequestContext(response, getHeaders(request),
                () -> encryptionService.decrypt(password, selectedAlgorithm, content));
    }

    /**
     * Computes a salted digest using the settings selected from headers and parameters.
     *
     * @param request request carrying optional encryption header overrides
     * @param response response that receives the operation headers
     * @param content text to hash
     * @param salt salt for the digest
     * @param iterations decimal iteration count
     * @param algorithm requested digest algorithm
     * @return encoded digest
     * @throws Exception if the iteration count or algorithm is invalid or hashing fails
     */
    protected String digest(HttpServletRequest request, HttpServletResponse response,
                            String content, String salt, String iterations, String algorithm) throws Exception {
        String selectedAlgorithm = headerOrParameter(request, ENCRYPTION_ALGORITHM, algorithm);
        String selectedSalt = headerOrParameter(request, ENCRYPTION_SALT, salt);
        String count = headerOrParameter(request, ENCRYPTION_ITERATIONS, iterations);
        return withRequestContext(response, getHeaders(request),
                () -> encryptionService.digest(selectedSalt, count, selectedAlgorithm, content));
    }

    /**
     * Lists the algorithms supported by the encryption service within the HTTP request context.
     *
     * @param request incoming HTTP request
     * @param response HTTP response to receive the operation headers
     * @return algorithm names grouped by operation
     * @throws Exception if the request context or algorithm lookup fails
     */
    protected Map<String, List<String>> algorithms(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return withRequestContext(response, getHeaders(request),
                encryptionService::listAlgorithms);
    }

    /**
     * Maps a failed cryptographic operation to the HTTP invalid-credential response and retains the
     * original failure as its cause.
     *
     * @param request incoming HTTP request
     * @param response the response to receive the error status
     * @param failure the cryptographic failure
     * @return the formatted HTTP error body
     * @throws Exception if formatting the error response fails
     */
    @ExceptionHandler(EncryptionOperationNotPossibleException.class)
    protected String handleEncryptionFailure(HttpServletRequest request, HttpServletResponse response,
                                             EncryptionOperationNotPossibleException failure) throws Exception {
        var error = new InvalidCredentialException("The encryption operation was not possible, most likely an incorrect decrypt passphrase.");
        error.initCause(failure);
        return handleException(request, response, error);
    }
}
