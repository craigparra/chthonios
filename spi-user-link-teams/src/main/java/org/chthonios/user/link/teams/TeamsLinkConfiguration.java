package org.chthonios.user.link.teams;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.link.LinkProviderFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;

/**
 * Supplies the {@code teams} link provider type, which reaches IAM over the bus and Microsoft Graph through a named
 * {@code bus-http} adapter.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class TeamsLinkConfiguration {
    /** Provides the link provider factory for Microsoft Teams. */
    @Bean
    LinkProviderFactory teamsLinkFactory(Iam iam, @Value(AUDIENCE_IAM) String audience, HttpAdapters adapters) {
        return new TeamsLinkFactory(iam, audience, adapters);
    }
}
