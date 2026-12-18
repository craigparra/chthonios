package org.chthonios.user.spi.link;

import org.chthonios.user.spi.SourceConfiguration;

/** One link provider type. Creation validates local settings without contacting the provider. */
public interface LinkProviderFactory {
    String type();
    LinkProvider create(SourceConfiguration config);
}
