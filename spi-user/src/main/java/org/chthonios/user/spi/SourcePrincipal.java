package org.chthonios.user.spi;

import java.util.Objects;

/** One account as a source describes it. {@code manager} is another principal's subject, or null. */
public record SourcePrincipal(String subject, String anchor, PrincipalKind kind, String displayName, String email,
                              String title, String department, String division, String company, String location,
                              String phone, String mobile, String manager) {
    /** Requires a subject, an anchor and a kind. */
    public SourcePrincipal {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(kind, "kind");
    }

    @Override public String toString() { return "SourcePrincipal"; }
}
