package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A person to notify, with the directory's spelling of the subject. {@code via} is {@code user} when the request named
 * the person, else {@code group:<name>} for the first expanded group that reached them. {@code preference} is the
 * person's choice for the request's type, opt-outs included, or null when there is none. {@code imComplete} is true
 * when every IM address lookup for the person answered, with an address or a definite none, and false when any was
 * busy, timed out or failed: then {@code addresses.im} may lack a channel the person has. Absent reads as false.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Recipient(String subject, String via, Addresses addresses, TypePreference preference,
                        boolean imComplete) {
    @Override
    public String toString() {
        return "Recipient[via=" + via + ", addresses=" + addresses + ", preference=" + preference + ", imComplete="
                + imComplete + "]";
    }
}
