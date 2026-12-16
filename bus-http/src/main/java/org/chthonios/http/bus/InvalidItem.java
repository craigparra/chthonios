package org.chthonios.http.bus;

import org.chthonios.core.model.HttpFailure;

final class InvalidItem extends IllegalArgumentException {
    private final HttpFailure failure;

    InvalidItem() {
        this(new HttpFailure("VALIDATION", "Invalid HTTP request"));
    }

    InvalidItem(HttpFailure failure) {
        super(failure.message());
        this.failure = failure;
    }

    HttpFailure failure() {
        return failure;
    }
}
