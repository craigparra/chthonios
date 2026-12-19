package org.chthonios.message.provider.smtp;

import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.message.spi.Delivery;
import org.chthonios.message.spi.DeliveryOutcome;
import org.chthonios.message.spi.DeliveryTarget;
import org.chthonios.message.spi.MessageProvider;
import org.chthonios.message.spi.ProviderContext;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.MAIL_STATUS;

/** Sends mail through a mail adapter. */
record SmtpProvider(MailAdapters adapters, String adapter) implements MessageProvider<MailRequest> {
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}");
    private static final DeliveryOutcome UNKNOWN = new DeliveryOutcome("unknown", null, "unconfirmed");

    @Override public List<Delivery> prepare(MailRequest message, ProviderContext context) {
        var headers = Map.of(CORRELATION_ID, context.correlationId());
        return List.of(new Delivery() {
            @Override public DeliveryTarget target() { return null; }

            @Override public DeliveryOutcome execute() {
                try {
                    var reply = adapters.send(adapter, message, headers);
                    var result = reply.getBody();
                    if ("failed".equals(result.status())) return new DeliveryOutcome("failed", null, "rejected");
                    if (!"accepted".equals(result.status()) || !"200".equals(reply.getHeader(MAIL_STATUS))) return UNKNOWN;
                    String reference = result.reference();
                    return new DeliveryOutcome("accepted",
                            reference != null && REFERENCE.matcher(reference).matches() ? reference : null, null);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return UNKNOWN;
                } catch (Exception lost) {
                    // Submission may have taken effect. Never retry or expose adapter diagnostics.
                    return UNKNOWN;
                }
            }
        });
    }
}
