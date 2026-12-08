package org.chthonios.iam.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.iam.model.PersonalAccessToken;
import org.chthonios.iam.service.IamService;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;
import static org.chthonios.core.conf.Properties.VERSIONS_AUDIENCE;
import static java.lang.String.format;
import static java.lang.String.join;

/**
 * <p>Route definitions for accessing the {@link IamService}.</p>
 * <p>PUBLIC.QUEUE.SERVICE.IAM.V1</p>
 *
 * @since 1.0.0
 */
@Component(IAM_ROUTES)
public class IamRoutes extends AbstractProcessor {

    Logger logger = LoggerFactory.getLogger(IamRoutes.class);

    @Value(IAM_QUEUE_ID)
    private String queueId;
    @Value(IAM_QUEUE_URI)
    private String queueUri;
    @Value(IAM_QUEUE_ID_SECURE)
    private String secureId;
    @Value(IAM_QUEUE_URI_SECURE)
    private String secureUri;
    @Value(IAM_QUEUE_ID_TRUSTED)
    private String trustedId;
    @Value(IAM_QUEUE_URI_TRUSTED)
    private String trustedUri;
    @Value(VERSIONS_AUDIENCE)
    private String serviceAudience;
    @Value(POLICY_QUEUE_URI_FWD_IAM)
    private String policyGatewayUri;

    @Autowired
    private IamService iamService;

    /**
     * Defines three Camel routes for the IAM service:
     * <ul>
     *   <li>{@code PUBLIC.QUEUE.SERVICE.IAM.V1} — dispatches authentication and token-management operations</li>
     *   <li>{@code PUBLIC.QUEUE.SERVICE.IAM.V1.SECURE} — forwards verify/details/PAT operations through the policy gateway</li>
     *   <li>{@code PUBLIC.QUEUE.SERVICE.IAM.V1.TRUSTED} — processes requests from externally authenticated users (e.g. Slack)</li>
     * </ul>
     *
     * @throws Exception if Camel route configuration fails
     */
    @Override
    public void configure() throws Exception {
        onException(Exception.class)
                .bean(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.queueUri)
                .id(this.queueId)
                .description("Chthonios IAM Service - Get Token")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s%s",this.getClass(), groupLoggingParameters))
                .process(IAM_ROUTES);

        from(this.secureUri)
                .id(this.secureId)
                .description("Chthonios IAM Service - Verify Token")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s.Secure%s",this.getClass(), groupLoggingParameters))
                .setHeader(POLICY_AUDIENCE).constant(this.serviceAudience)
                .setHeader(POLICY_OPERATION).simple(format("${header.%s}",IAM_OPERATION))
                .to(policyGatewayUri);

        from(this.trustedUri)
                .id(this.trustedId)
                .description("Chthonios IAM Service - Trusted")
                .process(CORRELATION_PROCESSOR)
                .to(format("log:%s.Trusted%s",this.getClass(), groupLoggingParameters))
                .process(IAM_TRUSTED_ROUTES);
    }

    /**
     * Processes an IAM exchange by dispatching to the correct {@link IamService} operation based on the
     * {@code x-chth-iam-operation} header value.  Supported operations are:
     * {@code auth}, {@code issue}, {@code tokens}, {@code revoke}, {@code details}, and {@code refresh}.
     * Sets an error header and body when the operation header is missing or unrecognised.
     *
     * @param exchange the Camel exchange containing request headers and body
     * @throws Exception if the underlying service operation fails
     */
    public void process(Exchange exchange) throws Exception {
        if (StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_OPERATION, String.class))) {
            logger.trace("Processing {} {} operation \"{}\".", CORRELATION_ID, exchange.getMessage().getHeader(CORRELATION_ID), exchange.getMessage().getHeader(IAM_OPERATION));

            switch (exchange.getMessage().getHeader(IAM_OPERATION, String.class)) {
                case IAM_OPERATION_AUTH:
                    String auth = exchange.getMessage().getHeader("authorization", String.class);
                    if (auth == null) exchange.getMessage().getHeader("Authorization", String.class);
                    String password = exchange.getMessage().getHeader(IAM_PASSWORD, String.class);
                    exchange.getMessage().removeHeader(IAM_PASSWORD);
                    String token = iamService.auth(
                            auth,
                            exchange.getMessage().getHeader(IAM_USERNAME, String.class),
                            password,
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_TYPE, String.class)) ? exchange.getMessage().getHeader(IAM_TOKEN_TYPE, String.class) : IAM_TOKEN_TYPE_JWT,
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) ? Long.valueOf(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) : null,
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_IDLE, String.class)) ? Long.valueOf(exchange.getMessage().getHeader(IAM_TOKEN_IDLE, String.class)) : null,
                            exchange.getMessage().getHeader(JWT_ALGORITHM, String.class)
                    );
                    exchange.getMessage().setHeader(IAM_TOKEN, token);
                    setBody(exchange, token);
                    break;
                case IAM_OPERATION_ISSUE:
                    PersonalAccessToken personalAccessToken = iamService.issuePersonalAccessToken(
                            exchange.getMessage().getHeader(IAM_TOKEN, String.class),
                            getBody(exchange, new TypeReference<>(){}),
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) ? Long.valueOf(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) : null);
                    setBody(exchange, personalAccessToken);
                    break;
                case IAM_OPERATION_TOKENS:
                    List<PersonalAccessToken> personalAccessTokens = iamService.getPersonalAccessTokens(
                            exchange.getMessage().getHeader(IAM_TOKEN, String.class));
                    setBody(exchange, personalAccessTokens);
                    break;
                case IAM_OPERATION_REVOKE:
                    iamService.revokePersonalAccessToken(
                            exchange.getMessage().getHeader(IAM_TOKEN, String.class),
                            getBody(exchange, new TypeReference<String>(){}));
                    break;
                case IAM_OPERATION_DETAILS:
                    AuthenticationDetails authenticationDetails = iamService.getAuthorisation(
                            exchange.getMessage().getHeader(IAM_TOKEN, String.class));
                    setBody(exchange, authenticationDetails);
                    break;
                case IAM_OPERATION_REFRESH:
                    String newToken = iamService.refresh(
                            exchange.getMessage().getHeader("authorization", String.class),
                            exchange.getMessage().getHeader(IAM_TOKEN, String.class),
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) ? Long.valueOf(exchange.getMessage().getHeader(IAM_TOKEN_TTL, String.class)) : null,
                            StringUtils.isNotEmpty(exchange.getMessage().getHeader(IAM_TOKEN_IDLE, String.class)) ? Long.valueOf(exchange.getMessage().getHeader(IAM_TOKEN_IDLE, String.class)) : null);
                    exchange.getMessage().setHeader(IAM_TOKEN, newToken);
                    setBody(exchange, newToken);
                    break;
                default:
                    exchange.getMessage().setHeader(EXCEPTION, "CacheOperationSetIncorrectly");
                    exchange.getMessage().setHeader(EXCEPTION_MESSAGE, format("Header %s value (%s) not one of [%s]", IAM_OPERATION, exchange.getMessage().getHeader(IAM_OPERATION),
                            join("|",
                                    IAM_OPERATION_AUTH,
                                    IAM_OPERATION_DETAILS,
                                    IAM_OPERATION_REFRESH,
                                    IAM_OPERATION_REVOKE,
                                    IAM_OPERATION_TOKENS,
                                    IAM_OPERATION_ISSUE
                                    )));
                    exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE, String.class));
                    break;
            }

            logger.trace("Completed {} {} operation \"{}\".", CORRELATION_ID, exchange.getMessage().getHeader(CORRELATION_ID), exchange.getMessage().getHeader(IAM_OPERATION));
        } else {
            exchange.getMessage().setHeader(EXCEPTION, "IamOperationNotSet");
            exchange.getMessage().setHeader(EXCEPTION_MESSAGE, format("Header %s not set", IAM_OPERATION));
            exchange.getMessage().setBody(exchange.getMessage().getHeader(EXCEPTION_MESSAGE));
        }
    }
}
