package org.chthonios.datastore.conf;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.chthonios.core.conf.Components.DATASTORE_IDEMPOTENT_REPOSITORY;
import static org.chthonios.core.conf.Components.DATASTORE_RESERVED_NAMESPACES;
import static org.chthonios.core.conf.Properties.*;

/**
 *  Datastore reserved namespaces
 *
 * @since 1.0.0
 */

@Configuration
public class DatastoreReservedNamespaceConf {

    @Value(DATASTORE_NAMESPACE) private String storeNamespace;
    @Value(DATASTORE_NAMESPACE_STORE) private String storeNamespaceStore;
    @Value(DATASTORE_NAMESPACE_SECRET) private String storeNamespaceSecret;

    @Value(DATASTORE_URL_REDIRECT) private String urlredirectNamespace;
    @Value(DATASTORE_URL_REDIRECT_SECRET) private String urlredirectNamespaceSecret;

    @Value(DATASTORE_IAC) private String iacNamespace;
    @Value(DATASTORE_IAC_SECRET) private String iacNamespaceSecret;

    @Value(DATASTORE_USER) private String userNamespace;
    @Value(DATASTORE_USER_SECRET) private String userNamespaceSecret;

    /**
     * Creates a {@link java.util.Map} of reserved namespace names to their corresponding secrets,
     * populated from application properties.  The map is used by the
     * {@link org.chthonios.datastore.service.DatastoreService} to validate namespace access.
     *
     * @return a {@link java.util.LinkedHashMap} of reserved namespace name to secret pairs
     */
    @Bean(DATASTORE_RESERVED_NAMESPACES)
    public Map<String, String> reservedDatastoreNamespaces (){
        Map<String, String> map = new LinkedHashMap<>();
        map.put(this.storeNamespace,this.storeNamespaceSecret);
        map.put(this.storeNamespaceStore,this.storeNamespaceStore);
        map.put(this.urlredirectNamespace,this.urlredirectNamespaceSecret);
        map.put(this.iacNamespace,this.iacNamespaceSecret);
        map.put(this.userNamespace,this.userNamespaceSecret);
        map.put(DATASTORE_IDEMPOTENT_REPOSITORY,this.storeNamespaceSecret);
        return map;
    }
}
