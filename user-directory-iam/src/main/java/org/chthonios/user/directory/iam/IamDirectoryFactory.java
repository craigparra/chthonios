package org.chthonios.user.directory.iam;

import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.DirectorySourceFactory;
import org.chthonios.user.spi.SourceConfiguration;

/**
 * Creates {@code iam} directory sources, which list the {@code file} and {@code db} users of the realm they scan.
 * Settings are {@code client-id} and {@code client-secret}: a client registered in each realm the source serves, with
 * IAM's audience and the scope {@code iam:directory}. No message quotes a setting.
 *
 * @since 1.0.0
 */
public final class IamDirectoryFactory implements DirectorySourceFactory {

    /** The type that directory instances name to use this factory. */
    public static final String TYPE = "iam";

    private final Iam iam;
    private final String audience;

    /**
     * @param iam      the bus client for IAM's realms
     * @param audience IAM's audience
     */
    public IamDirectoryFactory(Iam iam, String audience) {
        this.iam = iam;
        this.audience = audience;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public DirectorySource create(SourceConfiguration config) {
        String id = config.settings().get("client-id");
        String secret = config.settings().get("client-secret");
        if (id == null || id.isBlank() || !id.chars().allMatch(c -> c >= ' ' && c <= '~')) {
            throw new IllegalArgumentException("The iam source '" + config.name() + "' needs a valid client-id");
        }
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("The iam source '" + config.name() + "' needs a client-secret");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("The iam source '" + config.name() + "' needs IAM's audience");
        }
        return new IamDirectorySource(config.name(), iam, audience, Iam.basic(id.trim(), secret.trim()));
    }
}
