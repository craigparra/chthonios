package org.chthonios.core.model.message;

import com.fasterxml.jackson.annotation.JsonInclude;

/** The outcome of one attempted unit. Unknown means the send may have taken effect. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeliveryResult(int unit, String transport, String provider, String target, String status,
                             String reference, String error) {
    /** Requires a provider instance and a known status. */
    public DeliveryResult {
        if (unit < 1 || transport == null || transport.isBlank() || provider == null || provider.isBlank()
                || !("accepted".equals(status) || "failed".equals(status) || "unknown".equals(status))) {
            throw new IllegalArgumentException("Invalid delivery result");
        }
    }

    @Override public String toString() {
        return "DeliveryResult[unit=" + unit + ", status=" + status + "]";
    }
}
