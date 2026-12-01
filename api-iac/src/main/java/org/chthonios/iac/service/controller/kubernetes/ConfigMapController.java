package org.chthonios.iac.service.controller.kubernetes;

import org.chthonios.iac.service.controller.ResourceController;
import org.springframework.stereotype.Component;

@Component("v1/configmap/controller")
/**
 * Stub {@link ResourceController} for
 * the ConfigMapController resource kind. Registered as a Spring bean so the resource
 * registry can discover and route requests for this kind.
 *
 * @since 1.0.0
 */
public class ConfigMapController implements ResourceController {

    @Override
    public String getApiVersion() {
        return "v1";
    }

    @Override
    public String getKind() {
        return "ConfigMap";
    }

}
