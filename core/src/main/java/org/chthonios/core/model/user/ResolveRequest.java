package org.chthonios.core.model.user;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Recipients to resolve, named by realm subject and group name, and the notification type whose preferences to
 * return (or null for none). Absent lists are empty. Missing names are kept so that the service refuses them with a
 * fixed message.
 */
public record ResolveRequest(List<String> users, List<GroupSelector> groups, String type) {
    /** Copies the names, keeping any null so that validation can refuse it. */
    public ResolveRequest {
        users = users == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(users));
        groups = groups == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(groups));
    }
}
