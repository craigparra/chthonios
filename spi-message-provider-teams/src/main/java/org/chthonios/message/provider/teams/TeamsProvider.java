package org.chthonios.message.provider.teams;

import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.im.InstantMessage;

import java.util.List;

record TeamsProvider(Connector connector) implements MessageProvider<InstantMessage> {
    // Personal chats arrive with the Graph install and chat lookup; until then a user target is refused.
    private static final DeliveryOutcome UNSUPPORTED = new DeliveryOutcome("failed", null, "unsupported");

    @Override public List<Delivery> prepare(InstantMessage message, ProviderContext context) {
        var correlation = context.correlationId();
        var text = message.content();
        return message.to().stream().map(TeamsTarget::parse).<Delivery>map(target -> new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                return switch (target) {
                    case TeamsTarget.Channel channel -> connector.post(channel.id(), text, correlation);
                    case TeamsTarget.User user -> UNSUPPORTED;
                };
            }
        }).toList();
    }
}
