package org.chthonios.http.bus;

import org.chthonios.core.model.HttpFailure;

/** Reports one invalid request in a batch. */
final class InvalidItem extends IllegalArgumentException {
    private final HttpFailure failure;

    InvalidItem() {
        this(new HttpFailure("VALIDATION", "Invalid HTTP request"));
    }

    InvalidItem(HttpFailure failure) {
        super(failure.message());
        this.failure = failure;
    }

    /** Returns the failure to reply with. */
    HttpFailure failure() {
        return failure;
    }
}
