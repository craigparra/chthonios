package org.chthonios.jwt.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.chthonios.jwt.model.IssueRequest;
import org.chthonios.jwt.model.KeysRequest;
import org.chthonios.jwt.model.VerifyRequest;
import org.chthonios.jwt.sdk.Jwt;
import org.chthonios.core.api.AbstractMessageApi;
import org.chthonios.jwt.service.TokenIssuerService;
import io.jsonwebtoken.JwtBuilder;
import org.apache.commons.lang3.StringUtils;
import tools.jackson.core.type.TypeReference;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * REST controller that exposes JSON Web Token (JWT) operations over HTTP.
 *
 * <p>Provides three endpoints: issuing a token, verifying a token, and exporting an issuer's keys.
 * Parameters come from a JSON body or from HTTP headers, and a header takes precedence. Query
 * parameters are ignored, so passphrases stay out of URLs and access logs. The work is done by
 * {@link TokenIssuerService}.</p>
 *
 * @since 1.0.0
 */
@Tag(name = "JSON Web Token (JWT) Service", description = "This API contains a simple JWT service, to issue and verify (parse) tokens.  Keys can be exported for validation in other services.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@SecurityRequirements
@RestController()
@RequestMapping(JWT_API_PATH)
@CrossOrigin()
public class JwtApi extends AbstractMessageApi {

    private static final String PEM_FILE = "application/x-pem-file";

    private final Jwt sdk;

    /** {@inheritDoc} */
    @Override
    protected Jwt getSdk() {
        return sdk;
    }

    @Value(JWT_QUEUE_URI)
    private String consumerUri;

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    private final TokenIssuerService tokenIssuerService;

    @Value(AUDIENCE_JWT)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    /**
     * Creates the JWT controller with its REST service and base-path message binding.
     *
     * @param tokenIssuerService service for the REST operations
     * @param sdk SDK for the base-path POST
     */
    public JwtApi(TokenIssuerService tokenIssuerService, Jwt sdk) {
        this.sdk = sdk;
        this.tokenIssuerService = tokenIssuerService;
    }

    /**
     * Issues a token for an issuer. A {@code x-chth-jwt-*} header overrides the matching body field.
     *
     * @param request incoming HTTP request
     * @param response response to receive the token's header and claims as headers
     * @param body token to issue, or null when every value comes from headers
     * @return the compact JWT, formatted for the response content type
     * @throws Exception if the issuer's passphrase is wrong or the token cannot be issued
     */
    @Operation(operationId = "issueJwt", summary = "Issue a JSON Web Token",
            description = "Issues a token for an issuer with the given claims. Ask for the none algorithm to get an unsigned token.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The compact token", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "400", description = "The algorithm is unknown or the request is malformed", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "The issuer passphrase is invalid", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
    @Parameters({
            @Parameter(name = JWT_ISSUER, description = "Issuer name. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "Issuer passphrase. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "JWT algorithm. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", allowableValues = {"none", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"}, defaultValue = TokenIssuerService.DEFAULT_ALGORITHM)),
            @Parameter(name = JWT_CONTENT, description = "Payload to sign in place of claims", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "some content")),
            @Parameter(name = JWT_CONTENT_TYPE, description = "MIME type of the payload", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "text/plain")),
            @Parameter(name = JWT_SUBJECT, description = "The sub claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "username")),
            @Parameter(name = JWT_AUDIENCE, description = "The aud claim, as a JSON list", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "[\"https://myapi.company.com\"]")),
            @Parameter(name = JWT_ID, description = "The jti claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "guid")),
            @Parameter(name = JWT_ISSUED_AT, description = "The iat claim in epoch milliseconds", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "0")),
            @Parameter(name = JWT_EXPIRATION, description = "The exp claim in epoch milliseconds", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "4102403760000")),
            @Parameter(name = JWT_NOT_BEFORE, description = "The nbf claim in epoch milliseconds", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "0")),
            @Parameter(name = JWT_CLAIMS, description = "Other claims, as a JSON map", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "{\"scope\":\"read_things\"}"))})
    @PostMapping(value = "/issue", produces = {"application/json", "text/plain"})
    public String issue(HttpServletRequest request, HttpServletResponse response,
                        @RequestBody(required = false) IssueRequest body) throws Exception {
        var input = body != null ? body
                : new IssueRequest(null, null, null, null, null, null, null, null, null, null, null, null);
        String issuer = headerOrParameter(request, JWT_ISSUER, input.issuer());
        String passphrase = headerOrParameter(request, JWT_ISSUER_PASSPHRASE, input.passphrase());
        String algorithm = headerOrParameter(request, JWT_ALGORITHM, input.algorithm());
        String contentType = headerOrParameter(request, JWT_CONTENT_TYPE, input.contentType());
        String token = withRequestContext(response, getHeaders(request), () -> {
            Map<String, Object> issued;
            if (StringUtils.isNotEmpty(contentType)) {
                issued = tokenIssuerService.issueToken(issuer, passphrase, algorithm,
                        headerOrParameter(request, JWT_CONTENT, input.content()), contentType);
            } else {
                issued = tokenIssuerService.issueToken(issuer, passphrase, algorithm,
                        headerOrParameter(request, JWT_SUBJECT, input.subject()),
                        jsonHeader(request, JWT_AUDIENCE, input.audience(), new TypeReference<>() {}),
                        headerOrParameter(request, JWT_ID, input.id()),
                        timestampHeader(request, JWT_ISSUED_AT, input.issuedAt()),
                        timestampHeader(request, JWT_EXPIRATION, input.expiration()),
                        timestampHeader(request, JWT_NOT_BEFORE, input.notBefore()),
                        jsonHeader(request, JWT_CLAIMS, input.claims(), new TypeReference<>() {}));
                response.setHeader(JWT_CLAIMS, toJson(((JwtBuilder) issued.get("jwtBuilder")).claims()));
            }
            response.setHeader(JWT_HEADER, toJson(((JwtBuilder) issued.get("jwtBuilder")).header()));
            return (String) issued.get("token");
        });
        return formatResponseContent(request, response, token);
    }

    /**
     * Verifies a token and returns its contents. A {@code x-chth-jwt-*} header overrides the
     * matching body field.
     *
     * @param request incoming HTTP request
     * @param response response to receive the verified token as a header
     * @param body token to verify, or null when every value comes from headers
     * @return the token's header, claims and digest
     * @throws Exception if the token is malformed, expired, or fails verification
     */
    @Operation(summary = "Verify a JSON Web Token",
            description = "Verifies a token with the named algorithm and returns its header, claims and digest.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The verified header, claims and digest", content = @Content(mediaType = "application/json", schema = @Schema(type = "object", example = "{\"header\":{\"alg\":\"HS256\"},\"payload\":{\"iss\":\"issuer\",\"sub\":\"user\"},\"digest\":\"wOyEHasFHo2a\"}"))),
            @ApiResponse(responseCode = "400", description = "The algorithm is unknown, or the token is malformed or has no claims", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "The issuer passphrase or signature is invalid, or the token uses another algorithm", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "403", description = "The token has expired or is not yet valid", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
    @Parameters({
            @Parameter(name = JWT_ISSUER, description = "Issuer name. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "Issuer passphrase. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "JWT algorithm. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", allowableValues = {"none", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"}, defaultValue = TokenIssuerService.DEFAULT_ALGORITHM)),
            @Parameter(name = JWT_TOKEN, description = "Token to verify. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string"))})
    @PostMapping(value = "/verify", produces = {"application/json", "text/plain"})
    public Object verify(HttpServletRequest request, HttpServletResponse response,
                         @RequestBody(required = false) VerifyRequest body) throws Exception {
        var input = body != null ? body : new VerifyRequest(null, null, null, null);
        return withRequestContext(response, getHeaders(request), () -> {
            Object verified = tokenIssuerService.getIssuedClaims(
                    headerOrParameter(request, JWT_ISSUER, input.issuer()),
                    headerOrParameter(request, JWT_ISSUER_PASSPHRASE, input.passphrase()),
                    headerOrParameter(request, JWT_ALGORITHM, input.algorithm()),
                    headerOrParameter(request, JWT_TOKEN, input.token()));
            response.setHeader(JWT_CLAIMS, toJson(verified));
            return verified;
        });
    }

    /**
     * Exports an issuer's keys as PEM: the public key, and the private key only when asked for.
     * A {@code x-chth-jwt-*} header overrides the matching body field.
     *
     * @param request incoming HTTP request
     * @param response response to receive the content type
     * @param body keys to export, or null when every value comes from headers
     * @return the PEM-encoded keys, as a PEM file or formatted for the response content type
     * @throws Exception if the issuer's passphrase is wrong or the algorithm has no key to export
     */
    @Operation(summary = "Export an issuer's keys",
            description = "Exports the issuer's public key as PEM. The private key, or an HMAC secret, is included only when asked for.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The PEM-encoded keys", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string")), @Content(mediaType = "application/x-pem-file", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "400", description = "The algorithm is unknown or has no public key", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "401", description = "The issuer passphrase is invalid", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
    @Parameters({
            @Parameter(name = JWT_ISSUER, description = "Issuer name. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "Issuer passphrase. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "JWT algorithm. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", allowableValues = {"none", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512", "PS256", "PS384", "PS512", "ES256", "ES384", "ES512"}, defaultValue = TokenIssuerService.DEFAULT_ALGORITHM)),
            @Parameter(name = JWT_INCLUDE_PRIVATE, description = "Whether to include the private key. Overrides the body", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "false"))})
    @PostMapping(value = "/keys", produces = {"application/json", "text/plain", PEM_FILE})
    public String keys(HttpServletRequest request, HttpServletResponse response,
                       @RequestBody(required = false) KeysRequest body) throws Exception {
        var input = body != null ? body : new KeysRequest(null, null, null, false);
        String pem = withRequestContext(response, getHeaders(request), () -> tokenIssuerService.getIssuerKeys(
                headerOrParameter(request, JWT_ISSUER, input.issuer()),
                headerOrParameter(request, JWT_ISSUER_PASSPHRASE, input.passphrase()),
                headerOrParameter(request, JWT_ALGORITHM, input.algorithm()),
                Boolean.parseBoolean(headerOrParameter(request, JWT_INCLUDE_PRIVATE, String.valueOf(input.includePrivate())))));
        if (StringUtils.contains(request.getHeader(HttpHeaders.ACCEPT), PEM_FILE)) {
            response.setHeader(HttpHeaders.CONTENT_TYPE, PEM_FILE);
        }
        return formatResponseContent(request, response, pem);
    }

    private <T> T jsonHeader(HttpServletRequest request, String header, T bodyValue, TypeReference<T> type) {
        String json = request.getHeader(header);
        if (json == null) return bodyValue;
        return json.isEmpty() ? null : objectMapper.readValue(json, type);
    }

    private Long timestampHeader(HttpServletRequest request, String header, Long bodyValue) {
        String value = request.getHeader(header);
        return value == null ? bodyValue : Long.valueOf(value);
    }
}
