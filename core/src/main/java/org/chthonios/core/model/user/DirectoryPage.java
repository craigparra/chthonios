package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** One page of search results. Stale marks a snapshot older than its refresh interval. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DirectoryPage(List<UserCard> cards, int total, Instant snapshotAt, boolean stale) {
    /** Copies the cards. */
    public DirectoryPage {
        cards = List.copyOf(cards);
    }
}
