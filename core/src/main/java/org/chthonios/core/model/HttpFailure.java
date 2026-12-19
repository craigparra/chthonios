package org.chthonios.core.model;

/** Why an HTTP request failed, as a code and a message. */
public record HttpFailure(String code, String message) {
    @Override public String toString() {
        return "HttpFailure";
    }
}
