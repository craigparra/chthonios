package org.chthonios.iam.sdk;

import org.chthonios.iam.bus.IamRoutes;
import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.sdk.Authentication;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iam.model.IssueTokenRequest;
import org.chthonios.iam.model.PersonalAccessToken;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_SDK;
import static org.chthonios.core.conf.Properties.IAM_QUEUE_URI_SECURE_SDK;

/**
 * Client side SDK class for the {@link IamRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Iam extends AbstractClient {

    @Value(IAM_QUEUE_URI_SDK)
    private String uri;
    @Value(IAM_QUEUE_URI_SECURE_SDK)
    private String secureUri;

    /** {@inheritDoc} */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }

    /**
     * Sends an authentication request to the IAM route and returns the issued token.
     *
     * @param authorization Basic authorization header value; used when username/password are absent
     * @param username      Active Directory {@code sAMAccountName}
     * @param password      password for the supplied username
     * @param tokenType     {@code "uuid"} or JWT algorithm name
     * @param tokenTtl      time-to-live in milliseconds as a string
     * @param tokenIdle     idle-timeout in milliseconds as a string
     * @param algorithm     the configured JWT signing algorithm, or blank to use it; any other name is refused
     * @return a {@link RemoteExchange} whose body contains the issued token string
     * @throws Exception if the bus request fails or authentication is refused
     */
    public RemoteExchange<String> getAuthenticatedToken(String authorization, String username, String password, String tokenType, String tokenTtl, String tokenIdle, String algorithm) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        Authentication.setLoginCredentials(remoteExchange, authorization, username, password);
        remoteExchange.setHeader(IAM_TOKEN_TYPE, tokenType);
        remoteExchange.setHeader(IAM_TOKEN_TTL, tokenTtl);
        remoteExchange.setHeader(IAM_TOKEN_IDLE, tokenIdle);
        remoteExchange.setHeader(JWT_ALGORITHM, algorithm);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_AUTH);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Sends a token-refresh request to the IAM route and returns the renewed token.
     *
     * @param authorization Bearer authorization header value; takes precedence over {@code token} when present
     * @param token         current token to refresh
     * @param ttl           new time-to-live in milliseconds as a string
     * @param idle          new idle-timeout in milliseconds as a string
     * @return a {@link RemoteExchange} whose body contains the newly issued token string
     * @throws Exception if the bus request fails or the current token is expired
     */
    public RemoteExchange<String> refreshAuthenticatedToken(String authorization, String token, String ttl, String idle) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeader(IAM_TOKEN, authorization != null && authorization.startsWith("Bearer ")
                ? authorization.substring("Bearer ".length()) : token);
        remoteExchange.setHeader(IAM_TOKEN_TTL, ttl);
        remoteExchange.setHeader(IAM_TOKEN_IDLE, idle);
        remoteExchange.setHeader(JWT_TOKEN_TTL, ttl);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_REFRESH);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Sends a token-verification request via the secure IAM route (policy gateway) and returns the
     * verified token.
     *
     * @param token     the token to verify
     * @param algorithm JWT signing algorithm
     * @param headers   additional request headers to propagate (e.g. correlation ID)
     * @return a {@link RemoteExchange} whose body contains the verified token string
     * @throws Exception if the bus request fails or the token is invalid/expired
     */
    public RemoteExchange<String> verifyToken(String token, String algorithm, Map<String, String> headers) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(JWT_ALGORITHM, algorithm);
        remoteExchange.setHeader(IAM_TOKEN, (remoteExchange.getHeader(IAM_TOKEN) != null ? remoteExchange.getHeader(IAM_TOKEN) : token));
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_VERIFY);
        return request(secureUri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Retrieves the {@link AuthenticationDetails} for the supplied token.
     *
     * @param token   the token whose details are requested
     * @param headers additional request headers to propagate
     * @return a {@link RemoteExchange} whose body contains the {@link AuthenticationDetails}
     * @throws Exception if the bus request fails or the token is unknown/expired
     */
    public RemoteExchange<AuthenticationDetails> getAuthenticationDetails(String token, Map<String, String> headers) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAM_TOKEN, (remoteExchange.getHeader(IAM_TOKEN) != null ? remoteExchange.getHeader(IAM_TOKEN) : token));
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_DETAILS);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Issues a personal access token (PAT) via the secure IAM route.
     *
     * @param issueTokenRequest the PAT creation parameters (name, audience, roles, optional expiry)
     * @param headers           additional request headers to propagate (must include authorising token)
     * @return a {@link RemoteExchange} whose body contains the issued {@link PersonalAccessToken}
     * @throws Exception if the bus request fails or the request exceeds the authorising token's grants
     */
    public RemoteExchange<PersonalAccessToken> issuePersonalAccessToken(IssueTokenRequest issueTokenRequest, Map<String, String> headers) throws Exception {
        RemoteExchange<IssueTokenRequest> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_ISSUE);
        remoteExchange.setBody(issueTokenRequest);
        return request(secureUri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Revokes the personal access token identified by {@code id} via the secure IAM route.
     *
     * @param id      the unique identifier of the personal access token to revoke
     * @param headers additional request headers to propagate (must include authorising token)
     * @return a {@link RemoteExchange} with an empty body on success
     * @throws Exception if the bus request fails or the token is not found
     */
    public RemoteExchange<String> revokePersonalAccessToken(String id, Map<String, String> headers) throws Exception {
        RemoteExchange<String> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setBody(id);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_REVOKE);
        return request(secureUri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /**
     * Returns all non-revoked personal access tokens for the subject of the authorising token via the secure
     * IAM route.
     *
     * @param headers additional request headers to propagate (must include authorising token)
     * @return a {@link RemoteExchange} whose body contains the list of {@link PersonalAccessToken} records
     * @throws Exception if the bus request fails or the authorising token is invalid
     */
    public RemoteExchange<List<PersonalAccessToken>> getPersonalAccessTokens(Map<String, String> headers) throws Exception {
        RemoteExchange<List<PersonalAccessToken>> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAM_OPERATION, IAM_OPERATION_TOKENS);
        return request(secureUri, remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }
}
