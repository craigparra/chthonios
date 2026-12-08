package org.chthonios.encryption.api;

import org.chthonios.core.api.AbstractApi;
import org.chthonios.encryption.sdk.Encryption;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.ENCRYPTION_API_PATH;

/**
 * API (HTTP protocol bridge) for the {@link org.chthonios.encryption.bus.EncryptionRoutes}.
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info(title = "Chthonios"))
@Tag(name = "Encryption Service", description = "This API contains a simple encryption (encrypt, decrypt and digest) service.", externalDocs = @ExternalDocumentation( description = "Source Code Repository", url= "https://github.com/craigparra/cthoniosservice-encryption/-/blob/main/README.md"))
@RestController()
@RequestMapping(ENCRYPTION_API_PATH)
@CrossOrigin
public class EncryptionApi extends AbstractApi {

    private final Encryption encryption;

    @Value(AUDIENCE_IAC)
    private String iacAudience;

    @Override
    protected String getAudience() {
        return iacAudience;
    }
    public EncryptionApi(Encryption encryption) {
        this.encryption = encryption;
    }

    @PostMapping(value = "/encrypt", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Encrypt content",
            description= "Encrypts content using a secret passphrase")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA==")) }),
    } )
    @Parameters({
            @Parameter(name = "passphrase", description = "The passphrase to use to encrypt the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to use to encrypt the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the encrypt", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="PBEWITHHMACSHA1ANDAES_128"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to encrypt",content = @Content( schema = @Schema(type = "EncryptRequest", example ="Encrypt This!")))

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
    public String postEncrypt(HttpServletRequest request, HttpServletResponse response, @RequestBody String content, @RequestParam(required = false, name = "passphrase") String passphrase, @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception {
        return formatResponseContent(request, response,this.encrypt(request,response,formatRequestContent(request,content),passphrase,algorithm));
    }


    @PostMapping(value = "/decrypt", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Decrypt content",
            description= "Decrypts content using a secret passphrase")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "Decrypt This!")) }),
    } )
    @Parameters({
            @Parameter(name = "passphrase", description = "The passphrase to use to encrypt the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_PASSPHRASE, description = "The passphrase to use to decrypt the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the decrypt", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="PBEWITHHMACSHA1ANDAES_128"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to encrypt",content = @Content( schema = @Schema(type = "DecryptRequest", example ="Encrypt This!")))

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
    public String  postDecrypt(HttpServletRequest request, HttpServletResponse response, @RequestBody String content, @RequestParam(required = false, name = "passphrase") String passphrase, @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception{
        return formatResponseContent(request, response,this.decrypt(request,response,formatRequestContent(request,content),passphrase,algorithm));
    }

    @PostMapping(value = "/digest", consumes = {"text/plain","application/json"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Digest content",
            description= "Digests content using a salt and number of iterations")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "j3oRi5U/VPGqSa8e6SsncGtFhrnT55Dja7HOcysg6cZMu+Et9aCUu6OesGe1AxvKW5Z7ZMnVwQBQ/CwcKRptXA==")) }),
    } )
    @Parameters({
            @Parameter(name = "salt", description = "The salt to use to digest the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = "iterations", description = "The number of iterations to use to encrypt the content (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="5")),
            @Parameter(name = ENCRYPTION_SALT, description = "The salt to use to digest the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="secret")),
            @Parameter(name = ENCRYPTION_ITERATIONS, description = "The number of iterations to use to encrypt the content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="5")),
            @Parameter(name = ENCRYPTION_ALGORITHM, description = "The algorithm to use for the digest", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="MD5"))
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody (description = "content to encrypt",content = @Content( schema = @Schema(type = "EncryptRequest", example ="Encrypt This!")))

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
                             @RequestParam(required = false, name = "salt") String salt, @RequestParam(required = false, name = "algorithm") String algorithm) throws Exception {
        return formatResponseContent(request, response,this.digest(request,response, formatRequestContent(request,content),salt,iterations,algorithm));
    }


    @GetMapping(value = {"/algorithms","/algorithms/"}, produces = {"application/json","text/plain"})
    @Operation(summary = "Returns supported algorithms for encryption and digests.",
            description= "Returns supported algorithms for encryption and digests.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json") }),
    } )


    /**
     * HTTP endpoint that returns all supported encryption and digest algorithms.
     *
     * @param request  the HTTP request (unused beyond content-negotiation)
     * @param response the HTTP response to which status headers are written
     * @return a JSON object with {@code "encrypt"} and {@code "digest"} keys, each containing a list of
     *         supported algorithm names
     * @throws Exception if the bus call fails
     */
    public String getVersions(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return formatResponseContent(request,response,this.algorithms(response));
    }

    /**
     * Delegates an encrypt operation to the {@link org.chthonios.encryption.sdk.Encryption} SDK,
     * preferring request headers over the supplied method arguments for passphrase and algorithm.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which bus reply headers are applied
     * @param content    the plain-text content to encrypt
     * @param passphrase the encryption passphrase (overridden by {@code x-chth-encryption-passphrase} header)
     * @param algorithm  the optional PBE algorithm (overridden by {@code x-chth-encryption-algorithm} header)
     * @return the Base64-encoded encrypted value
     * @throws Exception if encryption fails
     */
    protected String encrypt (HttpServletRequest request, HttpServletResponse response, String content, String passphrase, String algorithm) throws Exception {
        return withRequestContext(
                response,
                encryption.encrypt(
                        content,
                        request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : passphrase,
                        request.getHeader(ENCRYPTION_ALGORITHM) != null ? request.getHeader(ENCRYPTION_ALGORITHM) : algorithm)
                ).getBody();
    }
    /**
     * Delegates a decrypt operation to the {@link org.chthonios.encryption.sdk.Encryption} SDK,
     * preferring request headers over the supplied method arguments for passphrase and algorithm.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which bus reply headers are applied
     * @param content    the Base64-encoded encrypted content to decrypt
     * @param passphrase the decryption passphrase (overridden by {@code x-chth-encryption-passphrase} header)
     * @param algorithm  the optional PBE algorithm (overridden by {@code x-chth-encryption-algorithm} header)
     * @return the decrypted plain-text value
     * @throws Exception if decryption fails
     */
    protected String decrypt (HttpServletRequest request, HttpServletResponse response, String content, String passphrase, String algorithm) throws Exception {
        return withRequestContext(
                response,
                encryption.decrypt(
                        content,
                        request.getHeader(ENCRYPTION_PASSPHRASE) != null ? request.getHeader(ENCRYPTION_PASSPHRASE) : passphrase,
                        request.getHeader(ENCRYPTION_ALGORITHM) != null ? request.getHeader(ENCRYPTION_ALGORITHM) : algorithm)
        ).getBody();
    }
    /**
     * Delegates a digest operation to the {@link org.chthonios.encryption.sdk.Encryption} SDK,
     * preferring request headers over the supplied method arguments for salt, iterations, and algorithm.
     *
     * @param request    the HTTP request whose headers are inspected for overrides
     * @param response   the HTTP response to which bus reply headers are applied
     * @param content    the content to digest
     * @param salt       the salt for the digest (overridden by {@code x-chth-encryption-salt} header)
     * @param iterations the number of digest iterations as a string (overridden by {@code x-chth-encryption-iterations} header)
     * @param algorithm  the optional digest algorithm (overridden by {@code x-chth-encryption-algorithm} header)
     * @return the Base64-encoded digest value
     * @throws Exception if the digest fails
     */
    protected String digest (HttpServletRequest request, HttpServletResponse response, String content, String salt, String iterations, String algorithm) throws Exception {

        return withRequestContext(
                response,
                encryption.digest(
                        content,
                        request.getHeader(ENCRYPTION_SALT) != null ? request.getHeader(ENCRYPTION_SALT) : salt,
                        request.getHeader(ENCRYPTION_ITERATIONS) != null ? request.getHeader(ENCRYPTION_ITERATIONS) : iterations,
                        request.getHeader(ENCRYPTION_ALGORITHM) != null ? request.getHeader(ENCRYPTION_ALGORITHM) : algorithm
                )
        ).getBody();

    }
    /**
     * Delegates an algorithms listing request to the {@link org.chthonios.encryption.sdk.Encryption} SDK.
     *
     * @param response the HTTP response to which bus reply headers are applied
     * @return a map with {@code "encrypt"} and {@code "digest"} keys, each containing a list of supported algorithms
     * @throws Exception if the bus call fails
     */
    protected Map<String, List<String>> algorithms (HttpServletResponse response) throws Exception {

        return withRequestContext(
                response,
                encryption.algorithms()
        ).getBody();

    }
}
