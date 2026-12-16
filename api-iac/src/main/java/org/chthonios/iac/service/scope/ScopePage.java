package org.chthonios.iac.service.scope;

import java.util.List;
import java.util.Optional;

record ScopePage(List<MemberView> members, Optional<String> cursor, Coverage coverage) {
    enum Coverage { COMPLETE, INCOMPLETE, UNKNOWN }
    ScopePage { members = List.copyOf(members); }
}
