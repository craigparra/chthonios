package org.chthonios.iam.api;

import org.springframework.beans.factory.annotation.Autowired;
import org.chthonios.iam.sdk.Iam;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.api.AbstractMessageApi;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.iam.service.IamService;
import org.chthonios.iam.model.IssueTokenRequest;
import org.chthonios.iam.model.PersonalAccessToken;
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
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * HTTP endpoints for {@link IamService} and operation-specific IAM policy checks.
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info(title = "Chthonios"))
@Tag(name = "IAM Service", description = "This API provide Identity and Access Management (IAM).  It presently authenticates against Active Directory, and issues a token (UUID, or  signed JWT) with relevant claims.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@RestController
@RequestMapping(IAM_API_PATH)
@CrossOrigin
public class IamApi extends AbstractMessageApi {

    @Autowired
    private Iam sdk;

    /** {@inheritDoc} */
    @Override
    protected Iam getSdk() {
        return sdk;
    }

    @Value(IAM_QUEUE_URI)
    private String consumerUri;

    /** {@inheritDoc} */
    @Override
    protected String getConsumerUri() {
        return consumerUri;
    }

    @Value(AUDIENCE_IAM)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    private final IamService iam;

    /**
     * Creates the controller for IAM REST operations.
     *
     * @param iam service that authenticates clients and manages their tokens
     */
    public IamApi(IamService iam) {
        this.iam = iam;
    }

    @GetMapping(value = "/auth/token", produces = {"application/json", "text/plain"})
    @Operation(summary = "Authenticated Token",
            description = "Gets a token (either cached UUID, or a JSON Web Token), for a user authenticated against ActiveDirectory (bind with a username and password).")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "401", description = "Bad credentials", content = {@Content(mediaType = "application/json", schema = @Schema(example = "Bad credentials | User account is locked | User account is disabled | Empty username is not allowed | Empty Password"))}),
    })
    @Parameters({
            @Parameter(name = "username", description = "Username to authenticate (binds to sAMAccountName in Active Directory)", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "password", description = "Password to authenticate (unsecure)", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "token-type", description = "The type of token to issue, either a cached UUID or JSON web token", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "token-ttl", description = "The duration (milliseconds) until the exp claim expires ", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "token-idle", description = "The duration (milliseconds) the token can remain idle before it expires", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use (optional)", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = {"password", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512"}, defaultValue = "RS256")),
            @Parameter(name = "authorization", description = "Basic authentication header (optional)", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
            @Parameter(name = IAM_USERNAME, description = "Username to authenticate (also sAMAccountName in Active Directory)", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
            @Parameter(name = IAM_PASSWORD, description = "Password to authenticate (secure)", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN_TTL, description = "The duration (milliseconds) until the exp claim expires", in = ParameterIn.HEADER, schema = @Schema(type = "string", defaultValue = "1800000")),
            @Parameter(name = IAM_TOKEN_IDLE, description = "The duration (milliseconds) the token can remain idle before it expires", in = ParameterIn.HEADER, schema = @Schema(type = "string", defaultValue = "1800000")),
            @Parameter(name = JWT_ALGORITHM, description = "The JWT signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string", allowableValues = {"password", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512"}, defaultValue = "RS256")),
    })
    /**
     * Issues an authentication token (UUID or JWT) after binding the caller's credentials against Active Directory.
     *
     * @param request    the incoming HTTP servlet request
     * @param response   the outgoing HTTP servlet response
     * @param username   optional username query parameter (overridden by {@code x-chth-iam-username} header)
     * @param password   optional password query parameter (overridden by {@code x-chth-iam-password} header)
     * @param tokenType  the type of token to issue ({@code uuid} or JWT algorithm name)
     * @param tokenTtl   time-to-live in milliseconds for the issued token
     * @param tokenIdle  idle-timeout in milliseconds before the token expires
     * @param algorithm  JWT signing algorithm (e.g. {@code RS256}, {@code HS256})
     * @return the issued token string, or {@code null} when a Basic-auth challenge was sent
     * @throws Exception if authentication or token issuance fails
     */
    public String getAuthToken(HttpServletRequest request, HttpServletResponse response,
                               @RequestParam(required = false, name = "username") String username,
                               @RequestParam(required = false, name = "password") String password,
                               @RequestParam(required = false, name = "token-type") String tokenType,
                               @RequestParam(required = false, name = "token-ttl") String tokenTtl,
                               @RequestParam(required = false, name = "token-idle") String tokenIdle,
                               @RequestParam(required = false, name = "algorithm") String algorithm
    ) throws Exception {
        if (this.basicAuthChallenge(request, response, username, password)) return null;
        return this.getAuthenticatedToken(request, response, username, password, tokenType, tokenTtl, tokenIdle, algorithm);
    }

    @GetMapping(value = "/auth/verify", produces = {"application/json", "text/plain"})
    @Operation(summary = "Verify Token",
            description = "Verifies a token via the policy gateway, and returns a success if valid (i.e. parses, and is non-expired and not premature)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "token", description = "The token to verify (optional)", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = {"password", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512"}, defaultValue = "RS256")),
            @Parameter(name = "authorization", description = "Bearer authentication header (optional)", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The token to verify", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
            @Parameter(name = JWT_ALGORITHM, description = "The token signing algorithm to use", in = ParameterIn.HEADER, schema = @Schema(type = "string", allowableValues = {"password", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512"}, defaultValue = "RS256")),
    })
    /**
     * Verifies that the supplied token is valid, non-expired, and non-premature via the policy gateway.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     optional token query parameter (overridden by {@code x-chth-iam-token} header)
     * @param algorithm JWT signing algorithm used when the token was issued
     * @return an empty body on successful verification
     * @throws Exception if token verification fails or the token is expired/invalid
     */
    public String getVerifyToken(HttpServletRequest request, HttpServletResponse response,
                                 @RequestParam(required = false, name = "token") String token,
                                 @RequestParam(required = false, name = "algorithm") String algorithm
    ) throws Exception {
        return this.verifyToken(request, response, token, algorithm);
    }

    @PostMapping(value = "/auth/refresh", produces = {"application/json", "text/plain"})
    @Operation(summary = "Refresh Token",
            description = "Refreshes a JWT token and gets a new JWT with a renewed and extended TTL / idle, for a prior one.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "token", description = "The refresh token provided for re-newing a JWT (optional))", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = "algorithm", description = "The JWT signing algorithm to use", in = ParameterIn.QUERY, schema = @Schema(type = "string", allowableValues = {"password", "HS256", "HS384", "HS512", "RS256", "RS384", "RS512"}, defaultValue = "RS256")),
            @Parameter(name = "authorization", description = "Bearer authentication header (optional)", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The JWT to refresh", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
            @Parameter(name = IAM_TOKEN_TTL, description = "The duration (milliseconds) until the exp claim expires", in = ParameterIn.HEADER, schema = @Schema(type = "string", defaultValue = "1800000")),
            @Parameter(name = IAM_TOKEN_IDLE, description = "The duration (milliseconds) the token can remain idle before it expires", in = ParameterIn.HEADER, schema = @Schema(type = "string", defaultValue = "1800000")),
    })
    /**
     * Refreshes an existing JWT token, returning a new JWT with a renewed TTL and idle period.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     optional refresh token query parameter (overridden by {@code x-chth-iam-token} header)
     * @param tokenTtl  new time-to-live in milliseconds for the refreshed token
     * @param tokenIdle new idle-timeout in milliseconds for the refreshed token
     * @return the newly issued token string
     * @throws Exception if the existing token is expired, invalid, or refresh fails
     */
    public String postRefreshedToken(HttpServletRequest request, HttpServletResponse response,
                                     @RequestParam(required = false, name = "token") String token,
                                     @RequestParam(required = false, name = "token-ttl") String tokenTtl,
                                     @RequestParam(required = false, name = "token-idle") String tokenIdle
    ) throws Exception {
        return this.refreshToken(request, response, token, tokenTtl, tokenIdle);
    }

    @GetMapping(value = "/auth/details", produces = {"application/json", "text/plain"})
    @Operation(summary = "Get details for issued token",
            description = "Get the authentication details for a given token")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "401", description = "Bad credentials", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Bad credentials | User account is locked | User account is disabled | Empty username is not allowed | Empty Password"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "token", description = "The token provided for retrieving details)", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The token to verify", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
    })
    /**
     * Returns the {@link AuthenticationDetails} (subject, audience, roles, expiry) for the supplied token.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     optional token query parameter (overridden by {@code x-chth-iam-token} header)
     * @return authentication details associated with the token
     * @throws Exception if the token is unknown, expired, or detail retrieval fails
     */
    public AuthenticationDetails getAuthDetails(HttpServletRequest request, HttpServletResponse response,
                                                @RequestParam(required = false, name = "token") String token
    ) throws Exception {
        return this.getAuthenticationDetails(request, response, token);
    }

    @PostMapping(value = "/auth/token/issue", produces = {"application/json", "text/plain"})
    @Operation(summary = "Issue a personal access token",
            description = "Issues a personal access token, with the audience, roles and TTL provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "401", description = "Bad credentials", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Bad credentials | User account is locked | User account is disabled | Empty username is not allowed | Empty Password"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "authorization", description = "The auth token provided for issuing a new personal access token", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The auth token provided for issuing a new personal access token", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "Token details to issue (audience, roles, expiry)", content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = IssueTokenRequest.class)))
    /**
     * Issues a personal access token (PAT) with the audience, roles, and expiry defined in the request body.
     *
     * @param request      the incoming HTTP servlet request (carries authorising token header)
     * @param response     the outgoing HTTP servlet response
     * @param tokenRequest the PAT creation parameters (name, audience, roles, optional expiry)
     * @return the newly issued {@link PersonalAccessToken} including the raw token value
     * @throws Exception if the authorising token is invalid, or the requested audience/roles exceed its grants
     */
    public PersonalAccessToken postIssuePersonalAccessToken(HttpServletRequest request, HttpServletResponse response,
                                                            @RequestBody IssueTokenRequest tokenRequest
    ) throws Exception {
        return this.issuePersonalAccessToken(request, response, tokenRequest);
    }

    @GetMapping(value = "/auth/tokens", produces = {"application/json", "text/plain"})
    @Operation(summary = "Get personal access tokens issued for a subject.",
            description = "Get personal access tokens issued for a subject (derived from authorizing token, which could itself be a PAT)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "401", description = "Bad credentials", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Bad credentials | User account is locked | User account is disabled | Empty username is not allowed | Empty Password"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "authorization", description = "The auth token provided for issuing a new personal access token", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The auth token provided for issuing a new personal access token", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
    })
    /**
     * Returns all non-revoked personal access tokens issued for the subject derived from the authorising token.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @return list of {@link PersonalAccessToken} records (raw token value is {@code null} for security)
     * @throws Exception if the authorising token is invalid or expired
     */
    public List<PersonalAccessToken> getGetPersonalAccessTokens(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return this.getPersonalAccessTokens(request, response);
    }

    @PostMapping(value = "/auth/token/revoke/{id}", produces = {"application/json", "text/plain"})
    @Operation(summary = "Revoke a personal access token by its id.",
            description = "Revoke a personal access token by its id.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074"))}),
            @ApiResponse(responseCode = "401", description = "Bad credentials", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Bad credentials | User account is locked | User account is disabled | Empty username is not allowed | Empty Password"))}),
            @ApiResponse(responseCode = "403", description = "Token expired", content = {@Content(mediaType = "text/plain", schema = @Schema(example = "Token expired"))}),
    })
    @Parameters({
            @Parameter(name = "id", description = "The ID of the token to be revoked", in = ParameterIn.PATH, schema = @Schema(type = "string")),
            @Parameter(name = "authorization", description = "The auth token provided for revoking a personal access token", in = ParameterIn.QUERY, schema = @Schema(type = "string")),
            @Parameter(name = IAM_TOKEN, description = "The auth token provided for revoking a personal access token", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "eyJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJUaGUgTG90dGVyeSBDb3Jwb3JhdGlvbiIsInN1YiI6InJvb3QiLCJhdWQiOlsiaHR0cHM6Ly9lc2ItZ2F0ZXdheS1tZXNzYWdlLXYxLmRldi5kZXZwbGF0Zm9ybS5jbG91ZCJdLCJpYXQiOjAsImV4cCI6NDEwMjQwMzc2MCwibmJmIjowLCJJTlRFUk5BTC4qIjoiKiJ9._T3A4s3ekFAEyCg0UP_HzwBUb5sANQnKPR2IzlL1074")),
    })
    /**
     * Revokes the personal access token identified by {@code id}, preventing future use.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @param id       the unique identifier of the personal access token to revoke
     * @return the requested token ID on success
     * @throws Exception if the authorising token is invalid, or the token to revoke is not found
     */
    public String postRevokePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, @PathVariable(name = "id") String id) throws Exception {
        return this.revokePersonalAccessToken(request, response, id);
    }

    /**
     * Delegates token issuance to the IAM service, preferring header values over query parameters.
     *
     * @param request       the incoming HTTP servlet request
     * @param response      the outgoing HTTP servlet response
     * @param username      username from query parameter (may be overridden by header)
     * @param password      password from query parameter (may be overridden by header)
     * @param tokenType     token type from query parameter (may be overridden by header)
     * @param tokenTtl      TTL in milliseconds from query parameter (may be overridden by header)
     * @param tokenIdle     idle-timeout in milliseconds from query parameter (may be overridden by header)
     * @param jwtAlgorithm  JWT signing algorithm from query parameter (may be overridden by header)
     * @return the issued token string formatted for the response content type
     * @throws Exception if authentication or token issuance fails
     */
    protected String getAuthenticatedToken(HttpServletRequest request, HttpServletResponse response, String username, String password, String tokenType, String tokenTtl, String tokenIdle, String jwtAlgorithm) throws Exception {
        var headers = operationHeaders(request, IAM_OPERATION_AUTH);
        String principal = headerOrParameter(request, IAM_USERNAME, username);
        String type = headerOrParameter(request, IAM_TOKEN_TYPE, tokenType);
        String ttl = headerOrParameter(request, IAM_TOKEN_TTL, tokenTtl);
        String idle = headerOrParameter(request, IAM_TOKEN_IDLE, tokenIdle);
        String algorithm = headerOrParameter(request, JWT_ALGORITHM, jwtAlgorithm);
        putIfPresent(headers, IAM_USERNAME, principal);
        putIfPresent(headers, IAM_TOKEN_TYPE, type);
        putIfPresent(headers, IAM_TOKEN_TTL, ttl);
        putIfPresent(headers, IAM_TOKEN_IDLE, idle);
        putIfPresent(headers, JWT_ALGORITHM, algorithm);
        String issued = withRequestContext(response, headers, () -> iam.auth(
                request.getHeader("Authorization"), principal, headerOrParameter(request, IAM_PASSWORD, password),
                StringUtils.defaultIfEmpty(type, IAM_TOKEN_TYPE_JWT), optionalLong(ttl), optionalLong(idle), algorithm));
        response.setHeader(IAM_TOKEN, issued);
        return formatResponseContent(request, response, issued);
    }

    /**
     * Checks the token against the IAM verification policy.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     token from query parameter (overridden by {@code x-chth-iam-token} header when present)
     * @param algorithm JWT signing algorithm from query parameter (overridden by header when present)
     * @return an empty body on successful verification
     * @throws Exception if token verification fails or the token is expired/invalid
     */
    protected String verifyToken(HttpServletRequest request, HttpServletResponse response, String token, String algorithm) throws Exception {
        String credential = requestToken(request, token);
        var headers = operationHeaders(request, IAM_OPERATION_VERIFY);
        putIfPresent(headers, JWT_ALGORITHM, headerOrParameter(request, JWT_ALGORITHM, algorithm));
        return withRequestContext(response, headers, () -> {
            policy.authorise(getAudience(), credential, IAM_OPERATION_VERIFY);
            return null;
        });
    }

    /**
     * Returns the authentication details resolved by the IAM verification policy.
     *
     * @param request  the incoming HTTP servlet request
     * @param response the outgoing HTTP servlet response
     * @param token    token from query parameter (overridden by {@code x-chth-iam-token} header when present)
     * @return authentication details for the supplied token
     * @throws Exception if the token is unknown, expired, or detail retrieval fails
     */
    protected AuthenticationDetails getAuthenticationDetails(HttpServletRequest request, HttpServletResponse response, String token) throws Exception {
        String credential = requestToken(request, token);
        return withRequestContext(response, operationHeaders(request, IAM_OPERATION_DETAILS), () -> {
            var verified = policy.authorise(getAudience(), credential, IAM_OPERATION_VERIFY);
            return objectMapper.readValue(verified.getHeader(IAM_AUTH_DETAILS), AuthenticationDetails.class);
        });
    }

    /**
     * Delegates token refresh to the IAM service, preferring header values over query parameters.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     current token from query parameter (overridden by header when present)
     * @param tokenTtl  new TTL in milliseconds (overridden by header when present)
     * @param tokenIdle new idle-timeout in milliseconds (overridden by header when present)
     * @return the newly issued token string
     * @throws Exception if the current token is expired, invalid, or refresh fails
     */
    protected String refreshToken(HttpServletRequest request, HttpServletResponse response, String token, String tokenTtl, String tokenIdle) throws Exception {
        var headers = operationHeaders(request, IAM_OPERATION_REFRESH);
        String ttl = headerOrParameter(request, IAM_TOKEN_TTL, tokenTtl);
        String idle = headerOrParameter(request, IAM_TOKEN_IDLE, tokenIdle);
        putIfPresent(headers, IAM_TOKEN_TTL, ttl);
        putIfPresent(headers, JWT_TOKEN_TTL, ttl);
        putIfPresent(headers, IAM_TOKEN_IDLE, idle);
        String refreshed = withRequestContext(response, headers, () -> iam.refresh(request.getHeader("Authorization"),
                headerOrParameter(request, IAM_TOKEN, token), optionalLong(ttl), optionalLong(idle)));
        response.setHeader(IAM_TOKEN, refreshed);
        return formatResponseContent(request, response, refreshed);
    }

    /**
     * Delegates PAT issuance to the IAM service, after checking the issue policy.
     *
     * @param request      the incoming HTTP servlet request (carries authorising token header)
     * @param response     the outgoing HTTP servlet response
     * @param tokenRequest the PAT creation parameters (name, audience, roles, optional expiry)
     * @return the newly issued {@link PersonalAccessToken}
     * @throws Exception if the authorising token is invalid, or the request exceeds its grants
     */
    protected PersonalAccessToken issuePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, IssueTokenRequest tokenRequest) throws Exception {
        String token = requestToken(request, null);
        return withAuthorisedToken(request, response, IAM_OPERATION_ISSUE, token,
                () -> iam.issuePersonalAccessToken(token, tokenRequest, optionalLong(request.getHeader(IAM_TOKEN_TTL))));
    }

    /**
     * Delegates PAT listing to the IAM service, after checking the tokens policy.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @return list of non-revoked {@link PersonalAccessToken} records for the authenticated subject
     * @throws Exception if the authorising token is invalid or expired
     */
    protected List<PersonalAccessToken> getPersonalAccessTokens(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String token = requestToken(request, null);
        return withAuthorisedToken(request, response, IAM_OPERATION_TOKENS, token, () -> iam.getPersonalAccessTokens(token));
    }

    /**
     * Delegates PAT revocation to the IAM service, after checking the revoke policy.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @param id       the unique identifier of the personal access token to revoke
     * @return the requested token ID on success
     * @throws Exception if the authorising token is invalid, or the token to revoke is not found
     */
    protected String revokePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, String id) throws Exception {
        String token = requestToken(request, null);
        return withAuthorisedToken(request, response, IAM_OPERATION_REVOKE, token, () -> {
            iam.revokePersonalAccessToken(token, id);
            return id;
        });
    }

    /**
     * Checks the token against the IAM audience and operation before invoking the action in the
     * request context.
     *
     * @param <T> result type of the action
     * @param request incoming HTTP request
     * @param response HTTP response to receive the operation headers
     * @param operation IAM operation to authorise
     * @param token credential to check
     * @param action action to run after authorisation
     * @return the result of the action
     * @throws Exception if authorisation or the action fails
     */
    private <T> T withAuthorisedToken(HttpServletRequest request, HttpServletResponse response, String operation,
                                      String token, Callable<T> action) throws Exception {
        return withRequestContext(response, operationHeaders(request, operation), () -> {
            policy.authorise(getAudience(), token, operation);
            return action.call();
        });
    }

    /**
     * Clears thread-local state and prepares correlation and operation headers for an IAM service
     * call.
     *
     * @param request incoming HTTP request
     * @param operation IAM operation to record
     * @return a mutable map containing the requested correlation ID and operation
     * @throws Exception if the request state cannot be cleared
     */
    private Map<String, String> operationHeaders(HttpServletRequest request, String operation) throws Exception {
        clear();
        var headers = new HashMap<String, String>();
        headers.put(CORRELATION_ID, request.getHeader(CORRELATION_ID));
        headers.put(IAM_OPERATION, operation);
        return headers;
    }

    /**
     * Resolves the IAM token from the request, using the supplied fallback when no token header or
     * Bearer credential is present.
     *
     * @param request incoming HTTP request
     * @param fallback token to use if the request supplies none
     * @return the selected token, possibly null
     * @throws Exception if request header extraction fails
     */
    private String requestToken(HttpServletRequest request, String fallback) throws Exception {
        return getHeaders(request).getOrDefault(IAM_TOKEN, fallback);
    }

    /**
     * Parses an optional decimal token lifetime.
     *
     * @param value decimal value, possibly null or empty
     * @return the parsed value, or null for missing input
     * @throws NumberFormatException if a nonempty value cannot be parsed as a long
     */
    private Long optionalLong(String value) {
        return StringUtils.isEmpty(value) ? null : Long.valueOf(value);
    }

    /**
     * Copies an optional operation parameter into the headers when its value is non-null.
     *
     * @param headers destination headers
     * @param name header name
     * @param value value to copy
     */
    private void putIfPresent(Map<String, String> headers, String name, String value) {
        if (value != null) headers.put(name, value);
    }
}
