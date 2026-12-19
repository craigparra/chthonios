package org.chthonios.core.model.notify;

import java.util.List;

/**
 * A notification: the {@code <service>/<event>} type, its severity (checked by the service, not here), the content, and
 * the users and groups to notify. Absent users and groups read as empty.
 */
public record NotifyRequest(String type, String severity, NotifyContent content, List<String> users,
                            List<GroupTarget> groups) {
    /** Requires a type, severity and content, and copies the recipients. */
    public NotifyRequest {
        if (type == null || severity == null || content == null) {
            throw new IllegalArgumentException("Missing notification field");
        }
        users = copy(users);
        groups = copy(groups);
    }

    private static <E> List<E> copy(List<E> source) {
        if (source == null) return List.of();
        for (E element : source) {
            if (element == null) throw new IllegalArgumentException("Missing notification target");
        }
        return List.copyOf(source);
    }

    @Override public String toString() {
        return "NotifyRequest[users=" + users.size() + ", groups=" + groups.size() + ", content="
                + (content != null) + "]";
    }
}
