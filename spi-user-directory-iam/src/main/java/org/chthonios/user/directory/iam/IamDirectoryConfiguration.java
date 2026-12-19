package org.chthonios.user.directory.iam;

import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;

/**
 * Supplies the {@code iam} directory source type, which reads a realm's own users from IAM over the bus.
 *
 * @since 1.0.0
 */
@AutoConfiguration
public class IamDirectoryConfiguration {

    /** Provides the directory source factory for IAM. */
    @Bean
    DirectorySourceFactory iamDirectoryFactory(Iam iam, @Value(AUDIENCE_IAM) String audience) {
        return new IamDirectoryFactory(iam, audience);
    }
}
