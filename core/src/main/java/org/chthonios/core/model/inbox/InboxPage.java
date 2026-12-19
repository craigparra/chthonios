package org.chthonios.core.model.inbox;

import java.util.List;

/** Pass nextBefore as the exclusive upper bound of the next page. Null marks the last page. */
public record InboxPage(List<InboxView> messages, Long nextBefore) {
    /** Copies the messages. */
    public InboxPage {
        messages = List.copyOf(messages);
    }
}
