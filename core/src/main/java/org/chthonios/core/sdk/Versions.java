package org.chthonios.core.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.bus.VersionsRoutes;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.bom.Version;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

import static org.chthonios.core.conf.Properties.VERSIONS_QUEUE_URI_SDK;

/**
 * Client side SDK class for the {@link VersionsRoutes}.
 *
 * @since 1.0.0
 */
@Component
public class Versions extends AbstractClient {

    @Value(VERSIONS_QUEUE_URI_SDK) private String uri;

    /**
     * Requests version attestation data from all deployment replicas matching the specified audience.
     *
     * @param audience The audience filter to scope the versions request, or {@code null} for all deployments
     * @return A {@link RemoteExchange} containing a list of {@link Version} objects from responding replicas
     * @throws Exception If the versions request fails or a remote exception is returned
     */
    public RemoteExchange<List<Version>> versions (String audience) throws Exception {
        return this.request(new RemoteExchange<String>(audience), new RemoteExchange<List<Version>>(), new TypeReference<List<Version>>(){});
    }

    /**
     * {@inheritDoc}
     *
     * @return The versions service queue URI
     */
    @Override
    protected String getRemoteUri() {
        return this.uri;
    }
}

