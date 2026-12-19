package org.chthonios.user.directory.graph;

import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;

/**
 * Supplies the {@code graph} directory source type, which reaches IAM over the bus and Microsoft Graph through a named
 * {@code bus-http} adapter.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class GraphDirectoryConfiguration {
    /** Provides the directory source factory for Microsoft Graph. */
    @Bean
    DirectorySourceFactory graphDirectoryFactory(Iam iam, @Value(AUDIENCE_IAM) String audience, HttpAdapters adapters) {
        return new GraphDirectoryFactory(iam, audience, adapters);
    }
}
