package org.chthonios.iam.service;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.ldap.model.LdapUser;
import org.chthonios.ldap.service.AbstractLdapUserService;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.iam.model.IssueTokenRequest;
import org.chthonios.iam.model.PersonalAccessToken;
import org.chthonios.jwt.sdk.Jwt;
import org.chthonios.jwt.service.KeyService;
import jakarta.annotation.PostConstruct;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>The IAM service provides bus access to authentication operations for JWT- or UUID-based tokens.
 *
 * @since 1.0.0
 */
@Component
public class IamService extends AbstractLdapUserService {

    // A token issued by a realm has scopes, which nothing that asks this service can check.
    private static final String BEFORE_REALMS = " and realm = 'default' and scopes_from_audience = true";

    @Autowired
    AuthenticationManager authenticationManager;
    @Autowired
    EncryptionService encryptionService;
    @Autowired
    Cache cacheServiceAdapter;
    @Autowired
    Jwt jwtServiceAdapter;
    @Autowired
    ObjectMapper objectMapper;
    @Autowired
    List<String> audiences = new ArrayList<>();
    @Autowired
    @Qualifier(JDBC_TEMPLATE_IAM)
    JdbcTemplate jdbcTemplate;

    @Value(IAM_RESERVED_ISSUER_NAME)
    private String reservedIssuerName;
    @Value(IAM_RESERVED_ISSUER_SECRET)
    private String reservedIssuerSecret;
    @Value(IAM_RESERVED_ISSUER_ALGORITHM)
    private String reservedIssuerAlgorithm;
    @Value(IAM_MAX_JWT_TTL)
    private long maxJwtTtl;
    @Value(IAM_MAX_JWT_IDLE)
    private long maxJwtIdle;
    @Value(IAM_MAX_UUID_TTL)
    private long maxUuidTtl;
    @Value(IAM_MAX_UUID_IDLE)
    private long maxUuidIdle;
    @Value(IAM_CACHE_NAMESPACE)
    private String cacheNamespace;
    @Value(IAM_CACHE_NAMESPACE_SECRET)
    private String cacheNamespaceSecret;
    @Value(IAM_CACHE_NAMESPACE_SALT)
    private String cacheNamespaceSalt;
    @Value(IAM_CACHE_NAMESPACE_ITERATIONS)
    private String cacheNamespaceIterations;
    @Value(IAM_DIGEST_SALT)
    private String digestSalt;
    @Value(IAM_DIGEST_ITERATIONS)
    private int digestIterations;

    /**
     * Stops IAM from starting with an algorithm that cannot sign its tokens.
     */
    @PostConstruct
    void requireSigningAlgorithm() {
        KeyService.requireSigningAlgorithm(reservedIssuerAlgorithm, "chthonios.service.iam.reserved.issuer.algorithm");
    }

    /**
     * Authenticates the caller against Active Directory and issues the requested token type.
     * Credentials may be supplied as explicit parameters or decoded from a Basic authorization header.
     *
     * @param authorization Basic authorization header value (e.g. {@code Basic dXNlcjpwYXNz}); used when
     *                      {@code username} and {@code password} are absent
     * @param username      the Active Directory {@code sAMAccountName} to authenticate
     * @param password      the password for the supplied username
     * @param tokenType     {@code "uuid"} for a cached UUID token, or any JWT algorithm name for a signed JWT
     * @param tokenTtl      time-to-live in milliseconds; defaults to 1 800 000 (30 min) when {@code null}
     * @param tokenIdle     idle-timeout in milliseconds; defaults to 1 800 000 (30 min) when {@code null}
     * @param jwtAlgorithm  the configured JWT signing algorithm, or blank to use it; any other name is refused
     * @return the issued token string (Base64-encoded UUID or signed JWT)
     * @throws Exception if authentication fails or the requested TTL/idle exceeds the configured maximum
     */
    public String auth(String authorization, String username, String password, String tokenType, Long tokenTtl, Long tokenIdle, String jwtAlgorithm) throws Exception {
        String principal = username;
        String credential = password;
        if (!(StringUtils.isNotEmpty(username) || StringUtils.isNotEmpty(password)) && StringUtils.isNotEmpty(authorization) && authorization.startsWith("Basic ")) {
            String[] list = new String(Base64.getDecoder().decode(authorization.replace("Basic ", "")), StandardCharsets.UTF_8).split(":");
            principal = list[0];
            credential = list.length > 1 ? list[1] : "";
        }
        Authentication authentication = authenticationManager.authenticate(new UsernamePasswordAuthenticationToken(principal, credential));

        String token;
        if (tokenType.equals("uuid")) {
            token = issueToken(this.getTokenPayload(authentication, tokenTtl != null && tokenTtl == 0 ? getTokenIdle(tokenIdle) : getTokenTtl(tokenTtl)), tokenTtl, tokenIdle);
        } else {
            token = this.issueJWTToken(
                    principal,
                    getAudience(),
                    getClaims(authentication),
                    jwtAlgorithm,
                    tokenTtl, tokenIdle, this.getTokenPayload(authentication, getTokenTtl(tokenTtl))
            );
        }

        return token;
    }

    /**
     * Issues a short-lived (10-second) JWT for a user whose identity is established by an external
     * authenticator such as Slack.  Resolves the LDAP user by username or e-mail address and assigns
     * the standard audience and LDAP-derived roles.
     *
     * @param usernameOrEmail the {@code sAMAccountName} or e-mail of the trusted user
     * @return a signed JWT valid for 10 seconds
     * @throws UnauthorisedAccessException if the user cannot be found in LDAP
     * @throws Exception if JWT issuance fails
     */
    public String authTrustedUser(String usernameOrEmail) throws Exception {
        var user = this.getAuthenticatedLdapUser(usernameOrEmail);

        long ttl = 10000;
        return this.issueJWTToken(
                user.getSAMAccountName(),
                getAudience(),
                getClaims(user),
                null,
                ttl, (long) 0, this.getTokenPayload(user, ttl)
        );
    }

    /**
     * Refreshes an existing token (UUID or JWT) and returns a new token with renewed TTL and idle period.
     * The current token is resolved from the Bearer authorization header when present, falling back to
     * the {@code currentToken} parameter.  For JWTs the header algorithm and claims are preserved in the
     * new token.
     *
     * @param authorization  Bearer authorization header (e.g. {@code Bearer eyJ...}); takes precedence over
     *                       {@code currentToken} when present
     * @param currentToken   the current token to refresh
     * @param tokenTtl       new time-to-live in milliseconds; defaults to 1 800 000 when {@code null}
     * @param tokenIdle      new idle-timeout in milliseconds; defaults to 1 800 000 when {@code null}
     * @return the newly issued token string
     * @throws UnauthorisedAccessException if the current token has expired and is no longer in the cache
     * @throws Exception if token inspection or issuance fails
     */
    public String refresh(String authorization, String currentToken, Long tokenTtl, Long tokenIdle) throws Exception {
        String authToken = currentToken;
        if (StringUtils.isNotEmpty(authorization) && authorization.startsWith("Bearer ")) {
            authToken = authorization.replace("Bearer ", "");
        }

        RemoteExchange<AuthenticationDetails> remoteExchange = cacheServiceAdapter.get(
                cacheNamespace,
                cacheNamespaceSecret,
                cacheNamespaceSalt,
                cacheNamespaceIterations,
                authToken,
                new TypeReference<>() {}
        );

        if (remoteExchange.isEmpty()) {
            throw new UnauthorisedAccessException("Authentication refresh failed: expired.");
        }
        AuthenticationDetails authenticationDetails = remoteExchange.getBody();

        String newToken;
        long ttl = getTokenTtl(tokenTtl);
        long idle = getTokenIdle(tokenIdle);
        if (isJWTToken(authToken)) {
            String[] parts = authToken.split("\\.");
            Map<String, Object> header = objectMapper.readValue(new String(Base64.getDecoder().decode(parts[0])), new TypeReference<>(){});
            Map<String, Object> payload = objectMapper.readValue(new String(Base64.getDecoder().decode(parts[1])), new TypeReference<>(){});

            Map<String, Object> claims = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : payload.entrySet()) {
                switch (entry.getKey()) {
                    case "iss", "sub", "exp", "iat", "nbf", "aud", "jti" -> {
                    }
                    default -> claims.put(entry.getKey(), entry.getValue());
                }
            }
            newToken = this.issueJWTToken(
                    (String) payload.get("sub"),
                    objectMapper.writer().writeValueAsString(payload.get("aud")),
                    objectMapper.writer().writeValueAsString(claims),
                    (String) header.get("alg"), ttl, idle, this.getTokenPayload(authenticationDetails, ttl)
            );
        } else {
            newToken = issueToken(this.getTokenPayload(authenticationDetails, ttl), ttl, idle);
        }

        return newToken;
    }

    private LdapUser getAuthenticatedLdapUser(String emailOrUsername) throws Exception {
        LdapUser user;
        try {
            user = this.getLdapUser(emailOrUsername);
        } catch (Exception e) {
            throw new UnauthorisedAccessException(e.getMessage());
        }

        if (user == null) {
            throw new UnauthorisedAccessException("User not found");
        }

        return user;
    }

    /**
     * Resolves the {@link AuthenticationDetails} for the supplied token without requiring the token to be active.
     * Handles three token types:
     * <ul>
     *   <li>JWT — decoded from the Base64-encoded payload directly</li>
     *   <li>PAT ({@code pat-} prefix) — looked up in the database by HMAC digest</li>
     *   <li>UUID — retrieved from the distributed cache</li>
     * </ul>
     *
     * @param token the token whose details are to be resolved
     * @return the {@link AuthenticationDetails} if the token is found and not revoked/expired,
     *         or {@code null} if no matching token exists
     * @throws Exception if token decoding, database lookup, or cache retrieval fails
     */
    public AuthenticationDetails getAuthorisation(String token) throws Exception {
        if (isJWTToken(token)) {
            String[] parts = token.split("\\.");
            Map<String, Object> payload = objectMapper.readValue(Base64.getDecoder().decode(parts[1]), new TypeReference<>(){});

            if (payload.containsKey("iss") && payload.get("iss").toString().startsWith("https://login.microsoftonline.com")) {
                var user = this.getAuthenticatedLdapUser(payload.get("email").toString());

                return new AuthenticationDetails(
                        user.getSAMAccountName(),
                        this.audiences,
                        (List<String>) payload.get("groups"),
                        Long.parseLong(payload.get("exp").toString()) * 1000
                );
            }

            return new AuthenticationDetails((String) payload.get("sub"), (List<String>) payload.get("aud"), (List<String>) payload.get("roles"), Long.parseLong(payload.get("exp").toString()) * 1000);
        } else if (isPATToken(token)) {
            long now = System.currentTimeMillis();
            String digest = this.encryptionService.digest(digestSalt, digestIterations, null, token);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("select id, subject, name, digest, expires, revoked from tokens where digest = ? and revoked = false and expires >= ?" + BEFORE_REALMS, digest, now);

            if (!rows.isEmpty()) {
                Map<String, Object> row = rows.getFirst();
                String id = row.get("id").toString();
                long expires = Long.parseLong(row.get("expires").toString());

                List<Map<String, Object>> tokenRoles = jdbcTemplate.queryForList("select id, role from token_roles where id = ?", id);
                List<Map<String, Object>> tokenAudiences = jdbcTemplate.queryForList("select id, url from token_audience where id = ?", id);

                List<String> roles = new ArrayList<>();
                List<String> audience = new ArrayList<>();
                for (Map<String, Object> role_row : tokenRoles) {
                    roles.add(role_row.get("role").toString());
                }
                for (Map<String, Object> url_row : tokenAudiences) {
                    audience.add(url_row.get("url").toString());
                }
                return new AuthenticationDetails(row.get("subject").toString(), audience, roles, expires);
            } else {
                return null;
            }
        } else {
            RemoteExchange<AuthenticationDetails> remoteExchange = cacheServiceAdapter.get(
                    cacheNamespace,
                    cacheNamespaceSecret,
                    cacheNamespaceSalt,
                    cacheNamespaceIterations,
                    token,
                    new TypeReference<>(){}
            );
            if (remoteExchange.isNotEmpty()) {
                return remoteExchange.getBody();
            } else {
                return null;
            }
        }
    }

    /**
     * Resolves authentication details and throws if the token is not found or has expired.
     *
     * @param token the token to validate and resolve
     * @return the {@link AuthenticationDetails} for the token
     * @throws InvalidCredentialException  if the token is unknown, expired, or revoked
     * @throws Exception if resolution fails
     */
    public AuthenticationDetails getSecureAuthorisation(String token) throws Exception {
        AuthenticationDetails authenticationDetails = getAuthorisation(token);
        if (authenticationDetails == null) {
            throw new InvalidCredentialException("Unknown token.");
        }
        return authenticationDetails;
    }

    private String issueToken(String tokenPayload, Long ttl, Long idle) throws Exception {
        String token = new String(Base64.getEncoder().encode(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        long ttlInSeconds = getTokenTtl(ttl) / 1000;
        long idleInSeconds = getTokenIdle(idle) / 1000;
        if (ttl != null && ttl == 0) {
            ttlInSeconds = 0;
        }

        if (ttlInSeconds > this.maxUuidTtl / 1000) {
            throw new UnauthorisedAccessException("Attempted to issue a token with a TTL greater than the maximum (" + this.maxUuidTtl + ")");
        }
        if (idleInSeconds > this.maxUuidIdle / 1000) {
            throw new UnauthorisedAccessException("Attempted to issue a token with an idle time greater than the maximum (" + this.maxUuidIdle + ")");
        }

        cacheServiceAdapter.put(cacheNamespace, cacheNamespaceSecret, cacheNamespaceSalt, cacheNamespaceIterations, token, tokenPayload, String.valueOf(ttlInSeconds), String.valueOf(idleInSeconds), false);
        return token;
    }

    /**
     * Issues a personal access token (PAT) scoped to the audience and roles specified in {@code tokenRequest}.
     * The authorising token must already have been granted all requested audience URLs and roles.
     * The PAT is stored in the {@code tokens}, {@code token_audience}, and {@code token_roles} tables within
     * a single transaction.
     *
     * @param authToken    the authorising token (UUID, JWT, or existing PAT) used to validate the request
     * @param tokenRequest the PAT creation parameters: name, audience URLs, roles, and optional expiry epoch-ms
     * @param tokenTtl     fallback TTL in milliseconds when {@code tokenRequest.expires()} is absent
     * @return the newly issued {@link PersonalAccessToken} (includes raw {@code pat-} token value)
     * @throws UnauthorisedAccessException if the expiry is in the past, exceeds one year, the audience is
     *                                     empty, or the requested audience/roles exceed the authorising grants
     * @throws Exception if database persistence or credential resolution fails
     */
    @Transactional
    public PersonalAccessToken issuePersonalAccessToken(String authToken, IssueTokenRequest tokenRequest, Long tokenTtl) throws Exception {
        long now = System.currentTimeMillis();
        String id = new String(Base64.getEncoder().encode(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        String token = "pat-" + new String(Base64.getEncoder().encode(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)));
        String digest = this.encryptionService.digest(digestSalt, digestIterations, null, token);
        long expires = tokenRequest.expires() != null ? tokenRequest.expires() : now + getTokenTtl(tokenTtl);
        AuthenticationDetails authenticationDetails = getSecureAuthorisation(authToken);
        if (expires < System.currentTimeMillis()) {
            throw new UnauthorisedAccessException("Attempted to issue a token with an expiry in the past.");
        }
        long endOfYear = LocalDateTime.now().plusYears(1).toInstant(ZoneOffset.UTC).toEpochMilli();
        if (expires >= endOfYear) {
            throw new UnauthorisedAccessException("Attempted to issue a token with an expiry longer than a year.");
        }
        if (tokenRequest.audience() == null || tokenRequest.audience().isEmpty()) {
            throw new UnauthorisedAccessException("Attempted to issue a token with no audience urls.");
        }
        if (!authenticationDetails.audience().containsAll(tokenRequest.audience())) {
            throw new UnauthorisedAccessException("Attempted to issue a token with an audience url that is not granted to the authorising token.");
        }
        if (!authenticationDetails.roles().containsAll(tokenRequest.roles())) {
            throw new UnauthorisedAccessException("Attempted to issue a token with a role that is not granted to the authorising token.");
        }
        jdbcTemplate.update("insert into tokens (id, subject, name, digest, expires, revoked) values (?,?,?,?,?,?)", id, authenticationDetails.subject(), tokenRequest.name(), digest, expires, false);
        for (String url : tokenRequest.audience()) {
            jdbcTemplate.update("insert into token_audience (id, url) values (?,?)", id, url);
        }
        for (String role : tokenRequest.roles()) {
            jdbcTemplate.update("insert into token_roles (id, role) values (?,?)", id, role);
        }
        return new PersonalAccessToken(id, authenticationDetails.subject(), tokenRequest.name(), token, tokenRequest.audience(), tokenRequest.roles(), expires, false);
    }

    /**
     * Returns all non-revoked personal access tokens issued for the subject of the authorising token.
     * Raw token values are not included in the returned records for security reasons.
     *
     * @param authToken the authorising token used to resolve the subject
     * @return a list of {@link PersonalAccessToken} records; empty when none exist
     * @throws Exception if the authorising token is invalid or the database query fails
     */
    public List<PersonalAccessToken> getPersonalAccessTokens(String authToken) throws Exception {
        AuthenticationDetails authenticationDetails = getSecureAuthorisation(authToken);
        String subject = authenticationDetails.subject();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("select id, subject, name, digest, expires, revoked from tokens where subject = ? and revoked = false" + BEFORE_REALMS, subject);
        List<PersonalAccessToken> personalAccessTokens = new ArrayList<>();
        if (!rows.isEmpty()) {
            for (Map<String, Object> row : rows) {
                String id = row.get("id").toString();
                List<Map<String, Object>> tokenRoles = jdbcTemplate.queryForList("select id, role from token_roles where id = ?", id);
                List<Map<String, Object>> tokenAudiences = jdbcTemplate.queryForList("select id, url from token_audience where id = ?", id);

                List<String> roles = new ArrayList<>();
                List<String> audience = new ArrayList<>();
                for (Map<String, Object> role_row : tokenRoles) {
                    roles.add(role_row.get("role").toString());
                }
                for (Map<String, Object> url_row : tokenAudiences) {
                    audience.add(url_row.get("url").toString());
                }
                personalAccessTokens.add(new PersonalAccessToken(
                        row.get("id").toString(),
                        row.get("subject").toString(),
                        row.get("name").toString(),
                        null,
                        audience,
                        roles,
                        Long.parseLong(row.get("expires").toString()),
                        false)
                );
            }
        }
        return personalAccessTokens;
    }

    /**
     * Marks the personal access token identified by {@code id} as revoked in the database.
     * Only tokens owned by the subject of the authorising token can be revoked.
     *
     * @param authToken the authorising token used to resolve the subject
     * @param id        the unique identifier of the personal access token to revoke
     * @throws Exception if the authorising token is invalid or the database update fails
     */
    public void revokePersonalAccessToken(String authToken, String id) throws Exception {
        AuthenticationDetails authenticationDetails = getSecureAuthorisation(authToken);
        jdbcTemplate.update("update tokens set revoked = true where id = ? and subject = ?" + BEFORE_REALMS, id, authenticationDetails.subject());
    }

    private String issueJWTToken(String principal, String audience, String claims, String jwtAlgorithm, Long tokenTtl, Long tokenIdle, String tokenPayload) throws Exception {
        if (StringUtils.isNotEmpty(jwtAlgorithm) && !jwtAlgorithm.equals(reservedIssuerAlgorithm)) {
            throw new BadRequestException(String.format("Tokens are signed with %1$s. Remove the algorithm or ask for %1$s.", reservedIssuerAlgorithm));
        }
        if (getTokenTtl(tokenTtl) > this.maxJwtTtl) {
            throw new UnauthorisedAccessException("Attempted to issue a token with an exp claim greater than the maximum (" + this.maxJwtTtl + ")");
        }
        long now = System.currentTimeMillis();
        String token = jwtServiceAdapter.issue(
                reservedIssuerName,
                reservedIssuerSecret,
                reservedIssuerAlgorithm,
                null,
                null,
                principal,
                audience,
                null,
                String.valueOf(now),
                String.valueOf((now + getTokenTtl(tokenTtl))),
                String.valueOf(now),
                claims).getBody();

        if (tokenIdle != null && tokenIdle > 0) {
            if (tokenIdle > this.maxJwtIdle) {
                throw new UnauthorisedAccessException("Attempted to issue a token with an exp claim greater than the maximum (" + this.maxJwtIdle + ")");
            }
            long idleInSeconds = tokenIdle / 1000;
            cacheServiceAdapter.put(cacheNamespace, cacheNamespaceSecret, cacheNamespaceSalt, cacheNamespaceIterations, token, tokenPayload, String.valueOf(0), String.valueOf(idleInSeconds), false);
        }

        return token;
    }

    private Long getTokenTtl(Long ttl) {
        return (ttl != null && ttl > 0 ? ttl : 1800000);
    }

    private Long getTokenIdle(Long idle) {
        return (idle != null && idle > 0 ? idle : 1800000);
    }

    private String getTokenPayload(Authentication authentication, Long ttl) throws Exception {
        AuthenticationDetails payload = new AuthenticationDetails(authentication.getName(), this.audiences, this.getRoles(authentication), System.currentTimeMillis() + ttl);
        return objectMapper.writer().writeValueAsString(payload);
    }

    private String getTokenPayload(AuthenticationDetails authenticationDetails, Long ttl) throws Exception {
        AuthenticationDetails payload = new AuthenticationDetails(authenticationDetails.subject(), this.audiences, authenticationDetails.roles(), System.currentTimeMillis() + ttl);
        return objectMapper.writer().writeValueAsString(payload);
    }

    private String getTokenPayload(LdapUser user, Long ttl) throws Exception {
        AuthenticationDetails payload = new AuthenticationDetails(user.getSAMAccountName(), this.audiences, getRoles(user), System.currentTimeMillis() + ttl);
        return objectMapper.writer().writeValueAsString(payload);
    }

    private String getAudience() throws Exception {
        return objectMapper.writer().writeValueAsString(this.audiences);
    }

    private String getClaims(Authentication authentication) throws Exception {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("roles", this.getRoles(authentication));
        return objectMapper.writer().writeValueAsString(claims);
    }

    private String getClaims(LdapUser user) throws Exception {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("roles", this.getRoles(user));
        return objectMapper.writer().writeValueAsString(claims);
    }

    private List<String> getRoles(Authentication authentication) {
        List<String> roles = new ArrayList<>();
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            roles.add(authority.getAuthority());
        }
        return roles;
    }

    private List<String> getRoles(LdapUser user) {
        List<String> roles = new ArrayList<>();
        for (String memberOf : user.getMemberOf()) {
            roles.add(memberOf.split(",")[0].split("=")[1]);
        }
        return roles;
    }

    private boolean isJWTToken(String token) {
        return token != null && token.contains(".");//token.split("\\.").length == 3;
    }

    private boolean isPATToken(String token) {
        return token != null && token.startsWith("pat-");//token.split("\\.").length == 3;
    }
}
