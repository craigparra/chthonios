package org.chthonios.iam.bus;

import org.chthonios.core.bus.AbstractProcessor;
import org.chthonios.iam.service.IamService;
import org.apache.camel.Exchange;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.core.bus.Headers.IAM_USER_HANDLE;
import static org.chthonios.core.conf.Components.IAM_TRUSTED_ROUTES;

/**
 * <p>Route definitions for accessing the {@link IamService} when the individual
 * making the request is known based on external authentication (e.g. Slack).</p>
 * <p>PUBLIC.QUEUE.SERVICE.IAM.V1.TRUSTED</p>
 *
 * @since 1.0.0
 */
@Component(IAM_TRUSTED_ROUTES)
public class IamTrustedRoutes extends AbstractProcessor {

    @Autowired
    IamService iamService;

    /**
     * Issues a short-lived JWT for a user whose identity is already established by an external authenticator
     * (e.g. a Slack user-handle).  Resolves the LDAP user matching {@code x-chth-iam-user-handle} and
     * delegates to {@link IamService#authTrustedUser(String)}.
     *
     * @param exchange the Camel exchange; must carry the {@code x-chth-iam-user-handle} header
     * @throws Exception if the user cannot be resolved in LDAP or token issuance fails
     */
    public void process(Exchange exchange) throws Exception {
        String token = iamService.authTrustedUser(exchange.getIn().getHeader(IAM_USER_HANDLE, String.class));
        exchange.getMessage().setHeader(IAM_TOKEN, token);
        setBody(exchange, token);
    }
}
