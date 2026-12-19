package org.chthonios.iac.service.scope;

import java.util.List;
import java.util.Optional;

/** One page of a scope's members, with a token for the next page and how complete the listing is. */
record ScopePage(List<MemberView> members, Optional<String> cursor, Coverage coverage) {
    /** Whether a listing shows every member. It is unknown until the last page, or without permission. */
    enum Coverage { COMPLETE, INCOMPLETE, UNKNOWN }
    ScopePage { members = List.copyOf(members); }
}
