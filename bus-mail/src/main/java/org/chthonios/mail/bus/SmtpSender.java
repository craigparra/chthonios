package org.chthonios.mail.bus;

import jakarta.mail.Message.RecipientType;
import jakarta.mail.MessagingException;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.apache.camel.attachment.AttachmentMessage;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;
import org.chthonios.mail.conf.MailProperties;
import org.eclipse.angus.mail.smtp.SMTPSendFailedException;
import org.eclipse.angus.mail.smtp.SMTPTransport;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.util.Properties;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Submit a resolved request once, without copying arbitrary headers into the message or session. */
@Component
public final class SmtpSender {
    private static final MailResult FAILED = new MailResult("failed", null, "SMTP submission failed");
    private static final MailResult UNKNOWN = new MailResult("unknown", null, "SMTP acceptance uncertain");
    private static final MailResult ACCEPTED = new MailResult("accepted", null, null);

    public MailResult send(MailProperties adapter, MailRequest request, AttachmentMessage files) {
        try {
            return submit(adapter, new MailEnvelope(request), files);
        } catch (MessagingException | UnsupportedEncodingException | IllegalArgumentException invalid) {
            return FAILED;
        }
    }

    MailResult submit(MailProperties adapter, MailEnvelope addresses, AttachmentMessage files) {
        if (addresses.request.attachmentsId() != null && (files == null || !files.hasAttachments())) return FAILED;
        var session = session(adapter, addresses.utf8);
        var message = new Submission(session);
        try (var smtp = new SMTPTransport(session, null)) {
            message.prepare(addresses, files);
            smtp.connect(adapter.host(), adapter.port(), adapter.username(), adapter.password());
            // Angus permits unauthenticated connections when the server has no AUTH extension.
            if (adapter.username() != null && !smtp.supportsExtension("AUTH") && !smtp.supportsExtension("AUTH=LOGIN")) {
                return FAILED;
            }
            if (addresses.utf8 && !smtp.supportsExtension("SMTPUTF8")) return FAILED;
            smtp.sendMessage(message, addresses.recipients.toArray(InternetAddress[]::new));
            message.accepted = true;
            return ACCEPTED;
        } catch (MessagingException | RuntimeException failure) {
            if (message.accepted) return ACCEPTED; // A QUIT failure cannot undo acceptance.
            if (failure instanceof SMTPSendFailedException reply
                    && reply.getReturnCode() >= 400 && reply.getReturnCode() < 600) return FAILED;
            return message.dataWritten ? UNKNOWN : FAILED;
        }
    }

    private static Session session(MailProperties adapter, boolean utf8) {
        var settings = new Properties();
        settings.setProperty("mail.mime.allowutf8", Boolean.toString(utf8));
        settings.setProperty("mail.smtp.connectiontimeout", "10000");
        settings.setProperty("mail.smtp.timeout", "30000");
        settings.setProperty("mail.smtp.writetimeout", "30000");
        settings.setProperty("mail.smtp.quitwait", "false");
        settings.setProperty("mail.smtp.sendpartial", "false");
        settings.setProperty("mail.smtp.starttls.enable", Boolean.toString(adapter.starttls()));
        settings.setProperty("mail.smtp.starttls.required", Boolean.toString(adapter.starttls()));
        settings.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        settings.setProperty("mail.smtp.auth", Boolean.toString(adapter.username() != null));
        settings.setProperty("mail.debug.auth.username", "false");
        return Session.getInstance(settings);
    }

    private static final class Submission extends MimeMessage {
        private boolean dataWritten;
        private boolean accepted;

        Submission(Session session) {
            super(session);
        }

        void prepare(MailEnvelope addresses, AttachmentMessage files) throws MessagingException {
            var request = addresses.request;
            setFrom(addresses.from);
            if (addresses.replyTo != null) setReplyTo(new InternetAddress[]{addresses.replyTo});
            if (request.subject() != null) setSubject(request.subject(), UTF_8.name());
            setRecipients(RecipientType.TO, addresses.to);
            setRecipients(RecipientType.CC, addresses.cc);

            String subtype = request.html() ? "html" : "plain";
            if (files == null || !files.hasAttachments()) {
                setText(request.content(), UTF_8.name(), subtype);
            } else {
                var parts = new MimeMultipart("mixed");
                var body = new MimeBodyPart();
                body.setText(request.content(), UTF_8.name(), subtype);
                parts.addBodyPart(body);
                for (var file : files.getAttachments().entrySet()) {
                    var part = new MimeBodyPart();
                    part.setDataHandler(file.getValue());
                    part.setDisposition(Part.ATTACHMENT);
                    part.setFileName(file.getKey());
                    // Even text attachments must retain the original line endings.
                    part.setHeader("Content-Transfer-Encoding", "base64");
                    parts.addBodyPart(part);
                }
                setContent(parts);
            }
            saveChanges();
        }

        // Angus follows this write with the final dot. From then on, a lost reply can mean acceptance.
        @Override public void writeTo(OutputStream out, String[] ignore) throws IOException, MessagingException {
            super.writeTo(out, ignore);
            dataWritten = true;
        }
    }
}
