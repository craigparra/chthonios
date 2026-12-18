package org.chthonios.core.model.user;

/** An instant-messaging address: the provider instance that delivers and its target. The target is never logged. */
public record ImTarget(String provider, String target) {
    @Override
    public String toString() {
        return "ImTarget[provider=" + provider + "]";
    }
}
