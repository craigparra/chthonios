package org.chthonios.core.model.user;

import java.util.List;

/**
 * Where a person can be reached: mail and SMS from the directory, IM from verified links, and the inbox, which is
 * always {@code user:<subject>}. Absent lists are empty. Addresses are never logged.
 */
public record Addresses(List<String> mail, List<String> sms, List<ImTarget> im, List<String> inbox) {
    /** Copies the addresses. */
    public Addresses {
        mail = mail == null ? List.of() : List.copyOf(mail);
        sms = sms == null ? List.of() : List.copyOf(sms);
        im = im == null ? List.of() : List.copyOf(im);
        inbox = inbox == null ? List.of() : List.copyOf(inbox);
    }

    @Override
    public String toString() {
        return "Addresses[mail=" + mail.size() + ", sms=" + sms.size() + ", im=" + im.size() + ", inbox="
                + inbox.size() + "]";
    }
}
