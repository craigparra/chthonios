package org.chthonios.iam.api;

import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.iam.bus.IamRoutes;
import org.chthonios.iam.sdk.Iam;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * API (HTTP protocol bridge) for the {@link IamRoutes}.
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info(title = "Chthonios"))
@Tag(name = "IAM Service", description = "This API provide Identity and Access Management (IAM).  It presently authenticates against Active Directory, and issues a token (UUID, or  signed JWT) with relevant claims.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@RestController
@RequestMapping(IAM_API_PATH)
@CrossOrigin
public class IamApi extends AbstractApi {

    @Value(AUDIENCE_IAM)
    private String audience;

    @Override
    protected String getAudience() {
        return audience;
    }

    @Autowired
    Iam iam;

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
     * @return the verified token string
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
     * @return an empty response body on success
     * @throws Exception if the authorising token is invalid, or the token to revoke is not found
     */
    public String postRevokePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, @PathVariable(name = "id") String id) throws Exception {
        return this.revokePersonalAccessToken(request, response, id);
    }

    /**
     * Delegates token issuance to the IAM SDK, preferring header values over query parameters.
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
        return formatResponseContent(request, response, withRequestContext(response, iam.getAuthenticatedToken(
                request.getHeader("authorization"),
                request.getHeader(IAM_USERNAME) != null ? request.getHeader(IAM_USERNAME) : username,
                request.getHeader(IAM_PASSWORD) != null ? request.getHeader(IAM_PASSWORD) : password,
                request.getHeader(IAM_TOKEN_TYPE) != null ? request.getHeader(IAM_TOKEN_TYPE) : tokenType,
                request.getHeader(IAM_TOKEN_TTL) != null ? request.getHeader(IAM_TOKEN_TTL) : tokenTtl,
                request.getHeader(IAM_TOKEN_IDLE) != null ? request.getHeader(IAM_TOKEN_IDLE) : tokenIdle,
                request.getHeader(JWT_ALGORITHM) != null ? request.getHeader(JWT_ALGORITHM) : jwtAlgorithm
        )).getBody());
    }

    /**
     * Delegates token verification to the IAM SDK via the policy gateway, preferring header values.
     *
     * @param request   the incoming HTTP servlet request
     * @param response  the outgoing HTTP servlet response
     * @param token     token from query parameter (overridden by {@code x-chth-iam-token} header when present)
     * @param algorithm JWT signing algorithm from query parameter (overridden by header when present)
     * @return the verified token string
     * @throws Exception if token verification fails or the token is expired/invalid
     */
    protected String verifyToken(HttpServletRequest request, HttpServletResponse response, String token, String algorithm) throws Exception {
        return withRequestContext(
                response,
                iam.verifyToken(
                        request.getHeader(IAM_TOKEN) != null ? request.getHeader(IAM_TOKEN) : token,
                        request.getHeader(JWT_ALGORITHM) != null ? request.getHeader(JWT_ALGORITHM) : algorithm,
                        getHeaders(request))
        ).getBody();
    }

    /**
     * Delegates authentication-details retrieval to the IAM SDK, preferring the header token value.
     *
     * @param request  the incoming HTTP servlet request
     * @param response the outgoing HTTP servlet response
     * @param token    token from query parameter (overridden by {@code x-chth-iam-token} header when present)
     * @return authentication details for the supplied token
     * @throws Exception if the token is unknown, expired, or detail retrieval fails
     */
    protected AuthenticationDetails getAuthenticationDetails(HttpServletRequest request, HttpServletResponse response, String token) throws Exception {
        return withRequestContext(
                response,
                iam.getAuthenticationDetails(
                        request.getHeader(IAM_TOKEN) != null ? request.getHeader(IAM_TOKEN) : token,
                        getHeaders(request)
                )).getBody();
    }

    /**
     * Delegates token refresh to the IAM SDK, preferring header values over query parameters.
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
        return formatResponseContent(request, response, withRequestContext(
                response,
                iam.refreshAuthenticatedToken(
                        request.getHeader("authorization"),
                        request.getHeader(IAM_TOKEN) != null ? request.getHeader(IAM_TOKEN) : token,
                        request.getHeader(IAM_TOKEN_TTL) != null ? request.getHeader(IAM_TOKEN_TTL) : tokenTtl,
                        request.getHeader(IAM_TOKEN_IDLE) != null ? request.getHeader(IAM_TOKEN_IDLE) : tokenIdle
                )).getBody());
    }

    /**
     * Delegates PAT issuance to the IAM SDK, forwarding all request headers for policy checks.
     *
     * @param request      the incoming HTTP servlet request (carries authorising token header)
     * @param response     the outgoing HTTP servlet response
     * @param tokenRequest the PAT creation parameters (name, audience, roles, optional expiry)
     * @return the newly issued {@link PersonalAccessToken}
     * @throws Exception if the authorising token is invalid, or the request exceeds its grants
     */
    protected PersonalAccessToken issuePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, IssueTokenRequest tokenRequest) throws Exception {
        return withRequestContext(
                response,
                iam.issuePersonalAccessToken(
                        tokenRequest,
                        getHeaders(request))
        ).getBody();
    }

    /**
     * Delegates PAT listing to the IAM SDK, forwarding all request headers for subject resolution.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @return list of non-revoked {@link PersonalAccessToken} records for the authenticated subject
     * @throws Exception if the authorising token is invalid or expired
     */
    protected List<PersonalAccessToken> getPersonalAccessTokens(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return withRequestContext(
                response,
                iam.getPersonalAccessTokens(getHeaders(request))
        ).getBody();
    }

    /**
     * Delegates PAT revocation to the IAM SDK, forwarding all request headers for subject validation.
     *
     * @param request  the incoming HTTP servlet request (carries authorising token header)
     * @param response the outgoing HTTP servlet response
     * @param id       the unique identifier of the personal access token to revoke
     * @return an empty response body on success
     * @throws Exception if the authorising token is invalid, or the token to revoke is not found
     */
    protected String revokePersonalAccessToken(HttpServletRequest request, HttpServletResponse response, String id) throws Exception {
        return withRequestContext(
                response,
                iam.revokePersonalAccessToken(id, getHeaders(request))
        ).getBody();
    }
}
