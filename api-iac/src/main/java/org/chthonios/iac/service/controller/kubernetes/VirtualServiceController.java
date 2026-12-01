package org.chthonios.iac.service.controller.kubernetes;

import org.chthonios.iac.service.controller.ResourceController;
import org.springframework.stereotype.Component;

@Component("networking.istio.io/v1alpha3/virtualservice/controller")
/**
 * Stub {@link ResourceController} for
 * the VirtualServiceController resource kind. Registered as a Spring bean so the resource
 * registry can discover and route requests for this kind.
 *
 * @since 1.0.0
 */
public class VirtualServiceController implements ResourceController {

    @Override
    public String getApiVersion() {
        return "networking.istio.io/v1alpha3";
    }

    @Override
    public String getKind() {
        return "VirtualService";
    }

}
