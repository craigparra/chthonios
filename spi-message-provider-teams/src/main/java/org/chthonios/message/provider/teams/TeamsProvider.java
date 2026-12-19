package org.chthonios.message.provider.teams;

import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.im.InstantMessage;

import java.util.List;

/** Sends instant messages to Teams channels and people. */
record TeamsProvider(Connector connector, PersonalChats chats) implements MessageProvider<InstantMessage> {
    // Graph runs before anything is posted, so no chat means nothing was sent.
    private static final DeliveryOutcome NO_CHAT = new DeliveryOutcome("failed", null, "no-chat");

    @Override public List<Delivery> prepare(InstantMessage message, ProviderContext context) {
        var correlation = context.correlationId();
        var text = message.content();
        return message.to().stream().map(TeamsTarget::parse).<Delivery>map(target -> new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                return switch (target) {
                    case TeamsTarget.Channel channel -> connector.post(channel.id(), text, correlation);
                    case TeamsTarget.User user -> personal(user.oid(), text, correlation);
                };
            }
        }).toList();
    }

    /** Post to the person's chat; a conversation the connector doesn't know is looked up again once. */
    private DeliveryOutcome personal(String oid, String text, String correlation) {
        var chat = chats.conversation(oid, correlation);
        if (chat == null) return NO_CHAT;
        var posted = connector.attempt(chat, text, correlation);
        if (!posted.missing()) return posted.outcome();
        var fresh = chats.refresh(oid, chat, correlation);
        if (fresh == null) return NO_CHAT;
        var retried = connector.attempt(fresh, text, correlation);
        // Don't keep a conversation the connector refused twice; the next delivery looks it up again.
        if (retried.missing()) chats.forget(oid, fresh);
        return retried.outcome();
    }
}
