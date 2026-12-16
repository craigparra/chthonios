package org.chthonios.core.model;

public record HttpFailure(String code, String message) {
    @Override public String toString() {
        return "HttpFailure";
    }
}
