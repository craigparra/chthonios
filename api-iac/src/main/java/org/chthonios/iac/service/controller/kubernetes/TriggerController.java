package org.chthonios.iac.service.controller.kubernetes;

import org.chthonios.iac.service.controller.ResourceController;
import org.springframework.stereotype.Component;

@Component("eventing.knative.dev/v1/trigger/controller")
/**
 * Stub {@link ResourceController} for
 * the TriggerController resource kind. Registered as a Spring bean so the resource
 * registry can discover and route requests for this kind.
 *
 * @since 1.0.0
 */
public class TriggerController implements ResourceController {

    @Override
    public String getApiVersion() {
        return "eventing.knative.dev/v1";
    }

    @Override
    public String getKind() {
        return "Trigger";
    }

}
