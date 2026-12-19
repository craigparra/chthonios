package org.chthonios.mail.bus;

import org.apache.camel.Exchange;
import org.apache.camel.attachment.AttachmentMessage;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.bus.AttachmentsProcessor;
import org.chthonios.core.model.mail.MailResult;
import org.chthonios.mail.conf.MailCatalog;
import org.chthonios.mail.conf.MailProperties;
import org.springframework.stereotype.Component;

import java.util.UUID;

import static org.chthonios.core.bus.Headers.ATTACHMENTS_ID;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;

/** Creates the routes of every mail adapter. */
@Component
public final class MailRoutes extends RouteBuilder {
    private final MailCatalog catalog;
    private final AttachmentsProcessor attachments;
    private final SmtpSender sender;

    /** Creates the routes over the configured adapters. */
    public MailRoutes(MailCatalog catalog, AttachmentsProcessor attachments, SmtpSender sender) {
        this.catalog = catalog;
        this.attachments = attachments;
        this.sender = sender;
    }

    @Override public void configure() {
        errorHandler(noErrorHandler());
        for (var adapter : catalog.ordered()) {
            from(adapter.consumerUri()).routeId(adapter.routeId() + " - Mail")
                    .process(exchange -> submit(exchange, adapter));
        }
    }

    private void submit(Exchange exchange, MailProperties adapter) {
        String correlation = null;
        MailEnvelope envelope;
        try {
            correlation = MailEnvelope.correlation(exchange.getMessage());
            envelope = MailEnvelope.read(exchange.getMessage(), adapter);
        } catch (Exception invalid) {
            MailEnvelope.write(exchange, correlation == null ? UUID.randomUUID().toString() : correlation,
                    400, new MailResult("failed", null, "Invalid mail request"));
            return;
        }

        AttachmentMessage files = null;
        if (envelope.request.attachmentsId() != null) {
            // Never forward caller-supplied Camel attachments or expose cache contents on the reply.
            var lookup = new DefaultExchange(exchange.getContext());
            lookup.getIn().setHeader(CORRELATION_ID, correlation);
            lookup.getIn().setHeader(ATTACHMENTS_ID, envelope.request.attachmentsId());
            try {
                attachments.process(lookup);
                files = lookup.getIn(AttachmentMessage.class);
            } catch (Exception failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                MailEnvelope.write(exchange, correlation, failure instanceof IllegalArgumentException ? 200 : 503,
                        new MailResult("failed", null, "Mail attachments unavailable"));
                return;
            }
        }
        MailEnvelope.write(exchange, correlation, 200, sender.submit(adapter, envelope, files));
    }
}
