package org.chthonios.jwt.api;

import org.chthonios.core.api.AbstractApi;
import org.chthonios.jwt.service.TokenIssuerService;
import io.jsonwebtoken.JwtBuilder;
import org.apache.commons.lang3.StringUtils;
import tools.jackson.core.type.TypeReference;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * REST controller that exposes JSON Web Token (JWT) operations over HTTP.
 *
 * <p>Provides three endpoints: issuing a signed JWT, verifying and parsing a signed JWT's
 * claims, and exporting the issuer's public/private signing keys. Each endpoint accepts
 * parameters either as query-string values or as HTTP headers; headers take precedence
 * when both are supplied. Delegates signing, verification and key export to {@link TokenIssuerService}.</p>
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info (title = "Chthonios"))
@Tag(name = "JSON Web Token (JWT) Service", description = "This API contains a simple JWT service, to issue and verify (parse) tokens.  Keys can be exported for validation in other services.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url= "https://github.com/craigparra/chthonios"))
@RestController()
@RequestMapping(JWT_API_PATH)
@CrossOrigin()
public class JwtApi extends AbstractApi {

    private final TokenIssuerService tokenIssuerService;

    @Value(AUDIENCE_JWT)
    private String audience;

    @Override
    protected String getAudience() {
        return audience;
    }

    public JwtApi(TokenIssuerService tokenIssuerService) {
        this.tokenIssuerService = tokenIssuerService;
    }

    @Operation(summary = "Get signed JSON Web Token",
            description= "Gets a signed JSON Web Token for a nominated issuer, with the provided claims.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content ={@Content(mediaType = "text/plain;text/plain;charset=UTF-8", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY"))}),
            @ApiResponse(responseCode = "401", description = "Issuer passphrase is invalid.", content ={@Content(mediaType = "text/plain", schema = @Schema(example = "Issuer passphrase is invalid"))}),
    } )
    @Parameters({
            @Parameter(name = "issuer", description = "The issuer name to use (in iss claim)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = "passphrase", description = "The issuer passphrase to reserve the issuer (unsecure)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.PATH, schema =@Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = "content", description = "Optional custom token payload content", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="some content")),
            @Parameter(name = "contentType", description = "Optional custom token payload content type", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="text/plain")),
            @Parameter(name = "subject", description = "The standard sub claim", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="username")),
            @Parameter(name = "audience", description = "The standard aud claim (a JSON list)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="{\"https://myapi.company.com\"}")),
            @Parameter(name = "id", description = "The standard id claim", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="guid")),
            @Parameter(name = "issuedAt", description = "The standard iat claim", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="1000")),
            @Parameter(name = "expiration", description = "The standard exp claim", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="4102403760000")),
            @Parameter(name = "notBefore", description = "The standard nbf claim", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="4102403760000")),
            @Parameter(name = "claims", description = "Other custom claims (a JSON map of key value pairs)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="{\"scope\":\"read_things\"}")),
            @Parameter(name = JWT_ISSUER, description = "The issuer name to use (in iss claim)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "The issuer passphrase to reserve the issuer (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "The JWT signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = JWT_CONTENT, description = "Optional custom token payload content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="some content")),
            @Parameter(name = JWT_CONTENT_TYPE, description = "Optional custom token payload content-type", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="text/plain")),
            @Parameter(name = JWT_SUBJECT, description = "The standard sub claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="username")),
            @Parameter(name = JWT_AUDIENCE, description = "The standard aud claim (a JSON list)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="{\"https://myapi.company.com\"}")),
            @Parameter(name = JWT_ID, description = "The standard id claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="guid")),
            @Parameter(name = JWT_ISSUED_AT, description = "The standard iat claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="0")),
            @Parameter(name = JWT_EXPIRATION, description = "The standard exp claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="4102403760000")),
            @Parameter(name = JWT_NOT_BEFORE, description = "The standard nbf claim", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="4102403760000")),
            @Parameter(name = JWT_CLAIMS, description = "Other custom claims (a JSON list of key value pairs)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="{\"scope\":\"read_things\"}"))
            })

    @GetMapping(value = "/signed/token", produces = {"application/json","text/plain"})
    /**
     * Issues a signed JSON Web Token for the specified issuer and claims.
     *
     * <p>Header values take precedence over identically named query-string parameters. Delegates
     * to {@link #issueSignedToken} and formats the response body via
     * {@code formatResponseContent}.</p>
     *
     * @param request     the incoming HTTP request, used to read JWT headers
     * @param response    the HTTP response, used to set JWT output headers
     * @param content     optional raw payload content (query param; overridden by header)
     * @param contentType MIME type of the payload content (query param; overridden by header)
     * @param issuer      the {@code iss} claim value (query param; overridden by header)
     * @param passphrase  the issuer passphrase used to reserve and authenticate the issuer
     * @param algorithm   the signing algorithm, e.g. {@code RS256} (query param; overridden by header)
     * @param subject     the {@code sub} claim value (query param; overridden by header)
     * @param audience    the {@code aud} claim as a JSON array string (query param; overridden by header)
     * @param id          the {@code jti} claim value (query param; overridden by header)
     * @param issuedAt    the {@code iat} claim as epoch millis (query param; overridden by header)
     * @param expiration  the {@code exp} claim as epoch millis (query param; overridden by header)
     * @param notBefore   the {@code nbf} claim as epoch millis (query param; overridden by header)
     * @param claims      additional custom claims as a JSON object string (query param; overridden by header)
     * @return the signed compact JWT string
     * @throws Exception if signing fails or the issuer passphrase is invalid
     */
    public String getIssueSignedToken(HttpServletRequest request, HttpServletResponse response,
                            @RequestParam(required = false, name = "content") String content,
                            @RequestParam(required = false, name = "contentType") String contentType,
                            @RequestParam(required = false, name = "issuer") String issuer,
                            @RequestParam(required = false, name = "passphrase") String passphrase,
                            @RequestParam(required = false, name = "algorithm") String algorithm,
                            @RequestParam(required = false, name = "subject") String subject,
                            @RequestParam(required = false, name = "audience") String audience,
                            @RequestParam(required = false, name = "id") String id,
                            @RequestParam(required = false, name = "issuedAt") String issuedAt,
                            @RequestParam(required = false, name = "expiration") String expiration,
                            @RequestParam(required = false, name = "notBefore") String notBefore,
                            @RequestParam(required = false, name = "claims") String claims
    ) throws Exception {
        return formatResponseContent(request,response,this.issueSignedToken(request,response, issuer, passphrase, algorithm, content, contentType, subject, audience, id, issuedAt, expiration, notBefore, claims));
    }

    @Operation(summary = "Verify, parse and return signed claims for a JSON Web Token",
            description= "Verify, parse and return signed claims for a JSON Web Token.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain;text/plain;charset=UTF-8", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY")) }),
            @ApiResponse(responseCode = "401", description = "JWT signature does not match locally computed signature. JWT validity cannot be asserted and should not be trusted.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "JWT signature does not match locally computed signature. JWT validity cannot be asserted and should not be trusted.")) }),
            @ApiResponse(responseCode = "403", description = "JWT expired.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "JWT expired | JWT premature")) }),
            } )
    @Parameters({
            @Parameter(name = "issuer", description = "The issuer name to use (in iss claim)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = "passphrase", description = "The issuer passphrase to reserve the issuer (unsecure)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.PATH, schema =@Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = "token", description = "The token to verify and parse (unsecure)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY")),
            @Parameter(name = JWT_ISSUER, description = "The issuer name to use (in iss claim)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "The issuer passphrase to reserve the issuer (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "The JWT signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = JWT_TOKEN, description = "Optional custom token payload content", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY")),
            })
    @GetMapping(value = "/signed/claims", produces = {"application/json","text/plain"})
    /**
     * Verifies and parses the claims of a signed JSON Web Token.
     *
     * <p>Header values take precedence over identically named query-string parameters. Delegates
     * to {@link #getSignedClaims}.</p>
     *
     * @param request    the incoming HTTP request, used to read JWT headers
     * @param response   the HTTP response, used to set JWT output headers
     * @param issuer     the {@code iss} claim value (query param; overridden by header)
     * @param passphrase the issuer passphrase (query param; overridden by header)
     * @param algorithm  the signing algorithm (query param; overridden by header)
     * @param token      the compact JWT string to verify (query param; overridden by header)
     * @return a map containing the JWT header, payload claims, and digest
     * @throws Exception if the token signature is invalid, the token has expired, or parsing fails
     */
    public Object getGetSignedClaims(HttpServletRequest request, HttpServletResponse response,
                           @RequestParam(required = false, name = "issuer") String issuer,
                           @RequestParam(required = false, name = "passphrase") String passphrase,
                           @RequestParam(required = false, name = "algorithm") String algorithm,
                           @RequestParam(required = false, name = "token") String token

    ) throws Exception {
        return this.getSignedClaims(request,response,issuer,passphrase,algorithm,token);
    }

    @Operation(summary = "Get issuer keys (signing)",
            description= "Gets the generated keys for the issuer.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain;text/plain;charset=UTF-8", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY")) }),
            @ApiResponse(responseCode = "401", description = "Issuer passphrase is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Issuer passphrase is invalid")) }),
            } )
    @Parameters({
            @Parameter(name = "issuer", description = "The issuer name to use (in iss claim)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = "passphrase", description = "The issuer passphrase to reserve the issuer (unsecure)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.PATH, schema =@Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = JWT_ISSUER, description = "The issuer name to use (in iss claim)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "The issuer passphrase to reserve the issuer (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "The JWT signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            })
    @GetMapping(value = "/issuer/keys", produces = {"application/json","text/plain"})
    /**
     * Returns the signing keys for the specified issuer as a PEM-encoded string.
     *
     * <p>Header values take precedence over identically named query-string parameters. Delegates
     * to {@link #getIssuerKeys} and formats the response body via {@code formatResponseContent}.</p>
     *
     * @param request    the incoming HTTP request, used to read JWT headers
     * @param response   the HTTP response, used to set JWT output headers
     * @param issuer     the issuer name (query param; overridden by header)
     * @param passphrase the issuer passphrase (query param; overridden by header)
     * @param algorithm  the algorithm that was used to generate the key pair (query param; overridden by header)
     * @return the PEM-encoded public (and private where applicable) key string
     * @throws Exception if the issuer passphrase is invalid or key export fails
     */
    public String getGetIssuerKeys(HttpServletRequest request, HttpServletResponse response,
                            @RequestParam(required = false, name = "issuer") String issuer,
                            @RequestParam(required = false, name = "passphrase") String passphrase,
                            @RequestParam(required = false, name = "algorithm") String algorithm

    ) throws Exception {
        return formatResponseContent(request,response,this.getIssuerKeys(request,response,issuer,passphrase,algorithm));
    }

    @Operation(summary = "Get issuer keys (signing): downloaded as pem file",
            description= "Gets the generated keys for the issuer, downloaded as pem file.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "text/plain;text/plain;charset=UTF-8", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJ0ZXN0In0.iTXC25stFbVLdTV8RLgV2-lq6pX54f4rjrhDjRnefnY")) }),
            @ApiResponse(responseCode = "401", description = "Issuer passphrase is invalid.", content = { @Content(mediaType = "text/plain", schema = @Schema(example = "Issuer passphrase is invalid")) }),
            } )
    @Parameters({
            @Parameter(name = "issuer", description = "The issuer name to use (in iss claim)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = "passphrase", description = "The issuer passphrase to reserve the issuer (unsecure)", in = ParameterIn.PATH, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.PATH, schema =@Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            @Parameter(name = JWT_ISSUER, description = "The issuer name to use (in iss claim)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="Some Issuer Pty Ltd")),
            @Parameter(name = JWT_ISSUER_PASSPHRASE, description = "The issuer passphrase to reserve the issuer (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="passphrase")),
            @Parameter(name = JWT_ALGORITHM, description = "The JWT signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string" ,allowableValues = {"password","HS256","HS384","HS512","RS256","RS384","RS512"}, defaultValue = "RS256")),
            })

    @GetMapping(value = "/issuer/keys.pem", produces = {"application/x-pem-file"})
    /**
     * Returns the signing keys for the specified issuer as a downloadable PEM file.
     *
     * <p>Identical to {@link #getGetIssuerKeys} but sets the response content-type to
     * {@code application/x-pem-file} so browsers prompt a file download. Header values take
     * precedence over query-string parameters.</p>
     *
     * @param request    the incoming HTTP request, used to read JWT headers
     * @param response   the HTTP response, used to set JWT output headers
     * @param issuer     the issuer name (query param; overridden by header)
     * @param passphrase the issuer passphrase (query param; overridden by header)
     * @param algorithm  the algorithm that was used to generate the key pair (query param; overridden by header)
     * @return the PEM-encoded public (and private where applicable) key string
     * @throws Exception if the issuer passphrase is invalid or key export fails
     */
    public String getIssuerKeysFile(HttpServletRequest request, HttpServletResponse response,
                          @RequestParam(required = false, name = "issuer") String issuer,
                          @RequestParam(required = false, name = "passphrase") String passphrase,
                          @RequestParam(required = false, name = "algorithm") String algorithm

    ) throws Exception {
        return this.getIssuerKeys(request,response,issuer,passphrase,algorithm);
    }

    /**
     * Issues a signed JWT. Request headers take precedence over query parameters.
     *
     * @param request     the incoming HTTP request, used to read JWT headers
     * @param response    the HTTP response, used to set JWT output headers
     * @param issuer      the {@code iss} claim value; header {@code JWT_ISSUER} takes precedence
     * @param passphrase  the issuer passphrase; header {@code JWT_ISSUER_PASSPHRASE} takes precedence
     * @param algorithm   the signing algorithm; header {@code JWT_ALGORITHM} takes precedence
     * @param content     optional raw payload content; header {@code JWT_CONTENT} takes precedence
     * @param contentType MIME type of the payload; header {@code JWT_CONTENT_TYPE} takes precedence
     * @param subject     the {@code sub} claim; header {@code JWT_SUBJECT} takes precedence
     * @param audience    the {@code aud} claim as a JSON array string; header {@code JWT_AUDIENCE} takes precedence
     * @param id          the {@code jti} claim; header {@code JWT_ID} takes precedence
     * @param issuedAt    the {@code iat} claim as epoch millis; header {@code JWT_ISSUED_AT} takes precedence
     * @param expiration  the {@code exp} claim as epoch millis; header {@code JWT_EXPIRATION} takes precedence
     * @param notBefore   the {@code nbf} claim as epoch millis; header {@code JWT_NOT_BEFORE} takes precedence
     * @param claims      additional custom claims as a JSON object string; header {@code JWT_CLAIMS} takes precedence
     * @return the signed compact JWT string
     * @throws Exception if signing fails or the issuer passphrase is invalid
     */
    public String issueSignedToken (HttpServletRequest request, HttpServletResponse response, String issuer, String passphrase, String algorithm, String content, String contentType, String subject, String audience, String id, String issuedAt, String expiration, String notBefore, String claims) throws Exception {
        var signing = signingParameters(request, issuer, passphrase, algorithm);
        var input = new HashMap<String, String>();
        putParameter(input, request, JWT_CONTENT, content);
        putParameter(input, request, JWT_CONTENT_TYPE, contentType);
        putParameter(input, request, JWT_SUBJECT, subject);
        putParameter(input, request, JWT_AUDIENCE, audience);
        putParameter(input, request, JWT_ID, id);
        putParameter(input, request, JWT_ISSUED_AT, issuedAt);
        putParameter(input, request, JWT_EXPIRATION, expiration);
        putParameter(input, request, JWT_NOT_BEFORE, notBefore);
        putParameter(input, request, JWT_CLAIMS, claims);

        return withRequestContext(response, responseHeaders(request, signing, JWT_OPERATION_ISSUE_SIGNED_TOKEN), () -> {
            Map<String, Object> issued;
            if (StringUtils.isNotEmpty(input.get(JWT_CONTENT_TYPE))) {
                issued = tokenIssuerService.issueToken(signing.issuer(), signing.passphrase(), signing.algorithm(),
                        input.getOrDefault(JWT_CONTENT, ""), input.get(JWT_CONTENT_TYPE));
            } else {
                List<String> audiences = optionalJson(input.get(JWT_AUDIENCE), new TypeReference<>() {});
                Map<String, Object> customClaims = optionalJson(input.get(JWT_CLAIMS), new TypeReference<>() {});
                issued = tokenIssuerService.issueToken(signing.issuer(), signing.passphrase(), signing.algorithm(),
                        input.get(JWT_SUBJECT), audiences, input.get(JWT_ID), timestamp(input.get(JWT_ISSUED_AT)),
                        timestamp(input.get(JWT_EXPIRATION)), timestamp(input.get(JWT_NOT_BEFORE)), customClaims);
                input.put(JWT_CLAIMS, toJson(((JwtBuilder) issued.get("jwtBuilder")).claims()));
            }
            input.put(JWT_HEADER, toJson(((JwtBuilder) issued.get("jwtBuilder")).header()));
            input.forEach(response::setHeader);
            return (String) issued.get("token");
        });
    }

    /**
     * Verifies and parses a signed JWT's claims. Request headers take precedence over query parameters.
     *
     * @param request    the incoming HTTP request, used to read JWT headers
     * @param response   the HTTP response, used to set JWT output headers
     * @param issuer     the {@code iss} claim value; header {@code JWT_ISSUER} takes precedence
     * @param passphrase the issuer passphrase; header {@code JWT_ISSUER_PASSPHRASE} takes precedence
     * @param algorithm  the signing algorithm; header {@code JWT_ALGORITHM} takes precedence
     * @param token      the compact JWT string to verify; header {@code JWT_TOKEN} takes precedence
     * @return a map containing the verified JWT header, payload claims, and digest
     * @throws Exception if verification fails, the token is expired, or parsing fails
     */
    public Object getSignedClaims (HttpServletRequest request, HttpServletResponse response, String issuer, String passphrase, String algorithm, String token) throws Exception {
        var signing = signingParameters(request, issuer, passphrase, algorithm);
        String compactToken = headerOrParameter(request, JWT_TOKEN, token);
        return withRequestContext(response, responseHeaders(request, signing, JWT_OPERATION_GET_SIGNED_CLAIMS), () -> {
            Object verified = tokenIssuerService.getIssuedClaims(signing.issuer(), signing.passphrase(), signing.algorithm(), compactToken);
            response.setHeader(JWT_CLAIMS, toJson(verified));
            response.setHeader(JWT_TOKEN, compactToken);
            return verified;
        });
    }

    /**
     * Retrieves the issuer's signing keys. Request headers take precedence over query parameters.
     *
     * @param request    the incoming HTTP request, used to read JWT headers
     * @param response   the HTTP response, used to set JWT output headers
     * @param issuer     the issuer name; header {@code JWT_ISSUER} takes precedence
     * @param passphrase the issuer passphrase; header {@code JWT_ISSUER_PASSPHRASE} takes precedence
     * @param algorithm  the algorithm identifying which key pair to export; header {@code JWT_ALGORITHM} takes precedence
     * @return the PEM-encoded public (and private where applicable) key string
     * @throws Exception if the issuer passphrase is invalid or key export fails
     */
    public String getIssuerKeys (HttpServletRequest request, HttpServletResponse response, String issuer, String passphrase, String algorithm) throws Exception {
        var signing = signingParameters(request, issuer, passphrase, algorithm);
        return withRequestContext(response, responseHeaders(request, signing, JWT_OPERATION_GET_ISSUER_KEYS),
                () -> tokenIssuerService.getIssuerKeys(signing.issuer(), signing.passphrase(), signing.algorithm()));
    }

    private record SigningParameters(String issuer, String passphrase, String algorithm) {}

    private SigningParameters signingParameters(HttpServletRequest request, String issuer, String passphrase, String algorithm) {
        String name = StringUtils.defaultIfEmpty(headerOrParameter(request, JWT_ISSUER, issuer), "default");
        return new SigningParameters(name,
                StringUtils.defaultIfEmpty(headerOrParameter(request, JWT_ISSUER_PASSPHRASE, passphrase), name),
                StringUtils.defaultIfEmpty(headerOrParameter(request, JWT_ALGORITHM, algorithm), "HS256"));
    }

    private Map<String, String> responseHeaders(HttpServletRequest request, SigningParameters signing, String operation) throws Exception {
        clear();
        var headers = new HashMap<String, String>();
        headers.put(CORRELATION_ID, request.getHeader(CORRELATION_ID));
        headers.put(JWT_OPERATION, operation);
        headers.put(JWT_ISSUER, signing.issuer());
        headers.put(JWT_ALGORITHM, signing.algorithm());
        return headers;
    }

    private String headerOrParameter(HttpServletRequest request, String header, String parameter) {
        String value = request.getHeader(header);
        return value == null ? parameter : value;
    }

    private void putParameter(Map<String, String> input, HttpServletRequest request, String header, String parameter) {
        String value = headerOrParameter(request, header, parameter);
        if (value != null) {
            input.put(header, value);
        }
    }

    private <T> T optionalJson(String json, TypeReference<T> type) {
        return StringUtils.isEmpty(json) ? null : objectMapper.readValue(json, type);
    }

    private Long timestamp(String value) {
        return value == null ? null : Long.valueOf(value);
    }
}
