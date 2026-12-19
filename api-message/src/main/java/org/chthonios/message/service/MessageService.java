package org.chthonios.message.service;

import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.MessageRequest;
import org.chthonios.message.resolve.MessageResolver;
import org.springframework.stereotype.Service;

import java.util.Map;

/** Resolves, plans and sends a message. */
@Service
public final class MessageService {
    private final MessageResolver resolver;
    private final DeliveryPlanner planner;
    private final DeliveryExecutor executor;

    /** Creates the service from its three steps. */
    public MessageService(MessageResolver resolver, DeliveryPlanner planner, DeliveryExecutor executor) {
        this.resolver = resolver;
        this.planner = planner;
        this.executor = executor;
    }

    /**
     * @throws MessageResolver.Invalid invalid metadata or selection (400)
     * @throws DeliveryPlanner.Invalid invalid prepared branches (400)
     * @throws DeliveryPlanner.Failure unexpected plugin failure before dispatch (500)
     * @throws DeliveryExecutor.Refused admission refused before dispatch (503)
     * @return the complete attempt (200), including any uncertain or failed units
     */
    public DeliveryReport send(MessageRequest request, Map<String, String> headers, String correlationId) {
        var branches = resolver.resolve(request, headers, correlationId);
        return executor.execute(planner.plan(branches));
    }
}
