package org.chthonios.core.model.mail;

/** Submission outcome. An unknown outcome may already have taken effect. */
public record MailResult(String status, String reference, String error) {
    /** Requires a known status. */
    public MailResult {
        if (!"accepted".equals(status) && !"failed".equals(status) && !"unknown".equals(status)) {
            throw new IllegalArgumentException("Invalid mail status");
        }
    }

    @Override public String toString() {
        return "MailResult[status=" + status + "]";
    }
}
