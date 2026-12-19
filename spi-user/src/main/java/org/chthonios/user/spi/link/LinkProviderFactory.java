package org.chthonios.user.spi.link;

import org.chthonios.user.spi.SourceConfiguration;

/** One link provider type. Creation validates local settings without contacting the provider. */
public interface LinkProviderFactory {
    /** Returns the name that settings use for this kind of provider. */
    String type();
    /** Creates a provider from its settings. */
    LinkProvider create(SourceConfiguration config);
}
