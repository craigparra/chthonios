package org.chthonios.iac.service.controller.kubernetes;

import org.chthonios.iac.service.controller.ResourceController;
import org.springframework.stereotype.Component;

@Component("security.istio.io/v1beta1/v1alpha3/authorizationpolicy/controller")
/**
 * Stub {@link ResourceController} for
 * the AuthorizationPolicyController resource kind. Registered as a Spring bean so the resource
 * registry can discover and route requests for this kind.
 *
 * @since 1.0.0
 */
public class AuthorizationPolicyController implements ResourceController {

    @Override
    public String getApiVersion() {
        return "security.istio.io/v1beta1";
    }

    @Override
    public String getKind() {
        return "AuthorizationPolicy";
    }

}
