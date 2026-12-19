package org.chthonios.message.provider.inbox;

import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Inbox;
import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;
import org.chthonios.message.transport.inbox.InboxContent;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.core.bus.Headers.INBOX_STATUS;

/** Delivers messages to Chthonios inboxes. */
record NativeProvider(Inbox inbox, Iam iam, String audience, NativeFactory.Client client)
        implements MessageProvider<InboxContent> {
    private static final DeliveryOutcome FAILED = new DeliveryOutcome("failed", null, "rejected");
    private static final DeliveryOutcome UNKNOWN = new DeliveryOutcome("unknown", null, "unconfirmed");

    @Override public List<Delivery> prepare(InboxContent content, ProviderContext context) {
        String correlation = context.correlationId();
        if (!context.fields().isEmpty() || correlation == null || correlation.isBlank()
                || correlation.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid inbox provider context");
        }
        var grant = new InboxGrant(iam, audience, client.secret(), correlation);
        var message = content.message();
        return content.to().stream().<Delivery>map(target -> new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                String token;
                try {
                    token = grant.bearer(client.realm(), client.id());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return FAILED;
                } catch (Exception unavailable) {
                    return FAILED;
                }
                if (Thread.currentThread().isInterrupted()) return FAILED;
                try {
                    var reply = inbox.deliver(target, message, Map.of(IAM_TOKEN, token, CORRELATION_ID, correlation));
                    if (reply.getHeader(INBOX_STATUS).startsWith("4")) return FAILED;
                    if (reply.getBody() == null) return UNKNOWN;
                    return new DeliveryOutcome("accepted", reply.getBody().id().toString(), null);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return UNKNOWN;
                } catch (Exception lost) {
                    return UNKNOWN;
                }
            }
        }).toList();
    }
}
