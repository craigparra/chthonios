package org.chthonios.core.model.mail;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** One message and its complete recipient envelope. An absent sender can inherit the adapter default. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MailRequest(
        List<String> to,
        List<String> cc,
        List<String> bcc,
        String from,
        String replyTo,
        String subject,
        String content,
        boolean html,
        String attachmentsId
) {
    /** Copies the recipients. */
    public MailRequest {
        to = to == null ? List.of() : List.copyOf(to);
        cc = cc == null ? List.of() : List.copyOf(cc);
        bcc = bcc == null ? List.of() : List.copyOf(bcc);
    }

    @Override public String toString() {
        return "MailRequest";
    }
}
