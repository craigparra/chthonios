package org.chthonios.policy.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.core.bus.Headers;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.sdk.Authentication;
import org.chthonios.jwt.sdk.Jwt;
import org.chthonios.jwt.service.KeyService;
import jakarta.annotation.PostConstruct;
import org.chthonios.policy.service.JwtValidationService;
import org.apache.camel.Exchange;
import org.apache.camel.LoggingLevel;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;

import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static java.lang.String.format;
import static java.lang.String.join;

/**
 * Enforces IAM and IAC operation policies on two Camel consumers. The gateway forwards an
 * authorised request to its destination. The claim-check service returns the authenticated
 * subject and details to the caller so it can perform the operation itself.
 *
 * @since 1.0.0
 */
@Component
public class PolicyRoutes extends AbstractProcessor {

    private static final String POLICY_SLIP_TOKEN = "direct:policy-jwt-checkToken";
    private static final Logger logger = LoggerFactory.getLogger(PolicyRoutes.class);

    private final Jwt jwt;
    private final Authentication authentication;
    private final JwtValidationService jwtValidationService;

    private Map<String, Map<String, List<String>>> operationRoles = new LinkedHashMap<>();

    @Value(POLICY_QUEUE_ID)
    private String gatewayId;
    @Value(POLICY_QUEUE_URI)
    private String gatewayUri;

    @Value(POLICY_QUEUE_ID_SERVICE)
    private String serviceId;
    @Value(POLICY_QUEUE_URI_SERVICE)
    private String serviceUri;

    @Value(AUDIENCE_IAC)
    private String iacAudience;
    @Value(IAC_QUEUE_URI_PRIVILEGED_FWD)
    private String iacServiceUri;

    @Value(AUDIENCE_IAM)
    private String iamAudience;
    @Value(IAM_QUEUE_URI_FWD)
    private String iamServiceUri;

    @Value(POLICY_RESERVED_ISSUER_NAME)
    private String reservedIssuerName;
    @Value(POLICY_RESERVED_ISSUER_SECRET)
    private String reservedIssuerSecret;
    @Value(POLICY_RESERVED_ISSUER_ALGORITHM)
    private String reservedIssuerAlgorithm;

    @Value(POLICY_QUEUE_URI_NOOP)
    private String noopForwardUri;
    @Value(POLICY_QUEUE_ID_NOOP)
    private String noopForwardId;

    /**
     * Configures token validation and the roles required for each audience and operation.
     *
     * @param operationRoles required roles keyed by audience, then by operation
     * @param jwt verifies tokens signed by the reserved issuer
     * @param authentication resolves tokens to subjects and role memberships
     * @param jwtValidationService validates Microsoft-issued tokens
     */
    public PolicyRoutes(@Qualifier(POLICY_OPERATION_ROLES) Map<String, Map<String, List<String>>> operationRoles,
                        Jwt jwt, Authentication authentication, JwtValidationService jwtValidationService) {
        this.operationRoles = operationRoles;
        this.jwt = jwt;
        this.authentication = authentication;
        this.jwtValidationService = jwtValidationService;
    }

    /**
     * Stops the policy gateway from starting with an algorithm that would accept unsigned tokens.
     */
    @PostConstruct
    void requireSigningAlgorithm() {
        KeyService.requireSigningAlgorithm(reservedIssuerAlgorithm, "chthonios.gateway.policy.reserved.issuer.algorithm");
    }

    /**
     * Processes the Camel exchange by calculating the routing slip for the request.
     *
     * @param exchange the Camel exchange to process
     * @throws Exception if routing slip calculation fails
     */
    public void process(Exchange exchange) throws Exception {
        this.calculateRoutingSlip(exchange);
    }

    /**
     * Calculates the routing slip and forward URI for the exchange based on the requested audience.
     * <p>
     * Reads the {@code POLICY_AUDIENCE} and {@code POLICY_OPERATION} headers, maps them to
     * a downstream service URI, and sets the {@code POLICY_ROUTING_SLIP} and {@code POLICY_FORWARD}
     * headers on the exchange.
     *
     * @param exchange the Camel exchange containing audience and operation headers
     * @throws UnauthorisedAccessException if the requested audience is absent or unknown
     */
    void calculateRoutingSlip(Exchange exchange) throws Exception {
        String forward = "";
        String slip = "";

        final String JWT_SLIP = POLICY_SLIP_TOKEN;

        if (StringUtils.isEmpty(exchange.getMessage().getHeader(POLICY_AUDIENCE, String.class))) {
            throw new UnauthorisedAccessException(format("No audience was requested in header %s.", POLICY_AUDIENCE));
        }

        // Check each audience and add the matching forward URI and policy slip checks
        if (exchange.getMessage().getHeader(POLICY_AUDIENCE).toString().equals(this.iamAudience)) {
            slip = StringUtils.isNotEmpty(slip) ? join(",", Arrays.asList(slip, JWT_SLIP)) : JWT_SLIP;
            forward = switch (exchange.getMessage().getHeader(POLICY_OPERATION).toString()) {
                case IAM_OPERATION_TOKENS, IAM_OPERATION_ISSUE, IAM_OPERATION_REVOKE -> this.iamServiceUri;
                default -> noopForwardUri;
            };
        } else if (exchange.getMessage().getHeader(POLICY_AUDIENCE).toString().equals(this.iacAudience)) {
            slip = StringUtils.isNotEmpty(slip) ? join(",", Arrays.asList(slip, JWT_SLIP)) : JWT_SLIP;
            forward = this.iacServiceUri;
        }

        if (StringUtils.isEmpty(slip)) {
            throw new UnauthorisedAccessException(format("Unknown audience (%s) requested in header %s.", exchange.getMessage().getHeader(POLICY_AUDIENCE).toString(), POLICY_AUDIENCE));
        }
        exchange.getMessage().setHeader(POLICY_ROUTING_SLIP, slip);
        exchange.getMessage().setHeader(POLICY_FORWARD, forward);
    }

    /**
     * Validates the IAM token present in the exchange headers.
     * <p>
     * Verifies both the JWT signature claims (when the token is a JWT) and the
     * token's IAM authentication details and operation-role membership.
     *
     * @param exchange the Camel exchange containing the {@code IAM_TOKEN} header
     * @throws InvalidCredentialException  if no token is present or the token is unknown/expired
     * @throws UnauthorisedAccessException if the caller lacks the required role for the operation
     */
    void checkToken(Exchange exchange) throws Exception {
        if (StringUtils.isEmpty((String) exchange.getMessage().getHeader(IAM_TOKEN))) {
            throw new InvalidCredentialException(format("No token was presented in header %s.", IAM_TOKEN));
        }
        checkJwtClaims(exchange);
        checkTokenClaims(exchange);
    }

    /**
     * Verifies the JWT signature claims of the token found in the exchange headers. Only executes verification when
     * the token appears to be a JWT (contains a {@code .}). Extracts signed claims using the configured reserved issuer
     * credentials.
     *
     * @param exchange the Camel exchange containing the {@code IAM_TOKEN} header
     * @throws Exception if JWT signature verification fails
     */
    void checkJwtClaims(Exchange exchange) throws Exception {
        var rawToken = exchange.getMessage().getHeader(IAM_TOKEN, String.class);
        if (tokenIsJWT(rawToken)) {
            Map<String, Object> payload = objectMapper.readValue(Base64.getDecoder().decode(rawToken.split("\\.")[1]), new TypeReference<>(){});

            if (payload.containsKey("iss") && payload.get("iss").toString().startsWith("https://login.microsoftonline.com")) {
                jwtValidationService.validateToken(rawToken);
                exchange.getMessage().setHeader(IAM_TOKEN, rawToken);
            } else {
                this.jwt.verify(reservedIssuerName, reservedIssuerSecret, reservedIssuerAlgorithm, rawToken).getBody();
            }
        }
    }

    /**
     * Verifies the token's IAM authentication details and operation-role authorisation.
     * <p>
     * Resolves the token to an {@link AuthenticationDetails} record, sets subject and
     * auth-details headers on the exchange, then checks that the caller holds at least
     * one of the required roles for the requested audience and operation.
     *
     * @param exchange the Camel exchange containing {@code IAM_TOKEN}, {@code POLICY_AUDIENCE},
     *                 and {@code POLICY_OPERATION} headers
     * @throws InvalidCredentialException  if the token is unknown or expired
     * @throws UnauthorisedAccessException if no operations are configured for the audience,
     *                                     no roles are defined for the operation, or the
     *                                     caller lacks a matching role
     */
    void checkTokenClaims(Exchange exchange) throws Exception {
        AuthenticationDetails authenticationDetails = authentication.getAuthenticationDetails((String) exchange.getMessage().getHeader(IAM_TOKEN)).getBody();
        if (authenticationDetails == null) {
            throw new InvalidCredentialException("Unknown or expired token.");
        }
        exchange.getMessage().setHeader(IAM_AUTH_DETAILS, toJSON(authenticationDetails));
        exchange.getMessage().setHeader(IAM_AUTH_SUBJECT, authenticationDetails.subject());

        Map<String, List<String>> audienceOperations = this.operationRoles.get((String) exchange.getMessage().getHeader(POLICY_AUDIENCE));
        if (audienceOperations == null) {
            throw new UnauthorisedAccessException(format("No operations defined for audience: %s.", exchange.getMessage().getHeader(POLICY_AUDIENCE)));
        }

        String operation = StringUtils.isNotEmpty((String) exchange.getMessage().getHeader(POLICY_OPERATION)) ? (String) exchange.getMessage().getHeader(POLICY_OPERATION) : POLICY_OPERATION_NOOP;
        List<String> operationRoles = audienceOperations.get(operation);
        if (operationRoles == null) {
            throw new UnauthorisedAccessException(format("No roles defined for audience: %s operation %s.", exchange.getMessage().getHeader(POLICY_AUDIENCE), operation));
        }
        if (!operationRoles.isEmpty()) {
            boolean roleFound = false;
            for (String role : operationRoles) {
                if (authenticationDetails.roles().contains(role)) {
                    roleFound = true;
                    break;
                }
            }
            if (!roleFound) {
                throw new UnauthorisedAccessException(format("No role matching membership found for audience: %s operation %s, requires one of [%s].", exchange.getMessage().getHeader(POLICY_AUDIENCE), operation, join("|", operationRoles)));
            }
        }
        logger.info("{} authorised for {} {}", authenticationDetails.subject(), Headers.CORRELATION_ID, exchange.getMessage().getHeader(CORRELATION_ID));
    }

    private boolean tokenIsJWT(String token) {
        return token != null && token.contains(".");//token.split("\\.").length == 3;
    }

    /**
     * No-op processor used as a sink for operations that do not require forwarding.
     *
     * @param exchange the Camel exchange (not modified)
     * @throws Exception not thrown; declared for interface compatibility
     */
    void noop(Exchange exchange) throws Exception {
        // do nothing, used as a sink for non-forwarding operations
        var x = 1;
    }


    /**
     * Registers the gateway and claim-check consumers, their shared token check, and the
     * no-op destination used for IAM operations handled by the caller.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.gatewayUri)
                .id(this.gatewayId)
                .description("Chthonios Policy Gateway")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s", this.getClass(), groupLoggingParameters))
                .process(this)
                .routingSlip(header(POLICY_ROUTING_SLIP))
                .removeHeader(POLICY_AUDIENCE)
                .removeHeader(POLICY_OPERATION)
                .choice()
                .when().groovy(format("headers['%s'] == null", EXCEPTION))
                .toD(format("${header.%s}", POLICY_FORWARD))
                .otherwise()
                .log(LoggingLevel.ERROR, format("${header.%s}:\n${header.%s}\nStack trace is:\n${header.%s}", EXCEPTION, EXCEPTION_MESSAGE, EXCEPTION_TRACE))
                .end()
                .removeHeader(IAM_AUTH_DETAILS)
                .removeHeader(IAM_AUTH_SUBJECT)
                .removeHeader(POLICY_ROUTING_SLIP)
                .removeHeader(POLICY_FORWARD);

        from(this.serviceUri)
                .id(this.serviceId)
                .description("Chthonios Policy Service")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s", this.getClass(), groupLoggingParameters))
                .process(this)
                .routingSlip(header(POLICY_ROUTING_SLIP))
                .removeHeader(POLICY_AUDIENCE)
                .removeHeader(POLICY_OPERATION)
                .choice()
                .when().groovy(format("headers['%s'] != null", EXCEPTION))
                .log(LoggingLevel.ERROR, format("${header.%s}:\n${header.%s}\nStack trace is:\n${header.%s}", EXCEPTION, EXCEPTION_MESSAGE, EXCEPTION_TRACE))
                .end()
                .removeHeader(POLICY_ROUTING_SLIP)
                .removeHeader(POLICY_FORWARD);

        from(POLICY_SLIP_TOKEN)
                .id("Policy - JWT - Check Token")
                .process(CORRELATION_PROCESSOR)
                .bean(this, POLICY_OPERATION_CHECK_TOKEN);

        from(noopForwardUri)
                .id(noopForwardId)
                .process(CORRELATION_PROCESSOR)
                .bean(this, POLICY_OPERATION_NOOP);
    }

}
