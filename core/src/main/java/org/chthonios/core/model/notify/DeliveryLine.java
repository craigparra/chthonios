package org.chthonios.core.model.notify;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One attempted delivery to a recipient. {@code fallback} is true when a lower-ranked channel was used.
 * {@code provider} is absent only on a {@code failed} line that was never sent because no provider instance was known.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeliveryLine(String transport, String provider, String status, String reference, String error,
                           boolean fallback) {
    /** Requires a transport and a known status. Only a failure may leave out the provider. */
    public DeliveryLine {
        if (transport == null || transport.isBlank() || provider != null && provider.isBlank()
                || provider == null && !"failed".equals(status)
                || !("accepted".equals(status) || "failed".equals(status) || "unknown".equals(status))) {
            throw new IllegalArgumentException("Invalid delivery line");
        }
    }

    @Override public String toString() {
        return "DeliveryLine[transport=" + transport + ", provider=" + provider + ", status=" + status
                + ", fallback=" + fallback + "]";
    }
}
