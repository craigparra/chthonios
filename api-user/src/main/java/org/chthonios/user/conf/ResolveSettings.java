package org.chthonios.user.conf;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits on recipient resolution. {@code memberLimit} is the most transitive members an expanded group may have;
 * a larger group is refused whole. {@code maxRecipients} is the most users and groups a request may name, and the
 * most distinct recipients it may resolve to; a larger request is refused whole.
 */
@ConfigurationProperties("chthonios.service.user.resolve")
public record ResolveSettings(@DefaultValue("500") int memberLimit, @DefaultValue("2000") int maxRecipients) {
    /** Requires positive limits. */
    @ConstructorBinding
    public ResolveSettings {
        if (memberLimit < 1) throw new IllegalArgumentException("Invalid resolve member limit");
        if (maxRecipients < 1) throw new IllegalArgumentException("Invalid resolve recipient limit");
    }
}
