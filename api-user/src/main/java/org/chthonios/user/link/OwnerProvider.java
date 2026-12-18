package org.chthonios.user.link;

import org.chthonios.user.spi.link.LinkMethod;
import org.chthonios.user.spi.link.LinkProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.Set;

/** The built-in {@code owner} instance: the directory account that owns a link set. Administrators link it. */
@Component
public class OwnerProvider implements LinkProvider {
    public static final String NAME = "owner";

    @Override public String name() { return NAME; }

    @Override public Set<LinkMethod> methods() { return Set.of(LinkMethod.ADMIN); }

    @Override public JsonNode summary(String externalId) {
        throw new UnsupportedOperationException("Owner summaries are not available yet");
    }
}
