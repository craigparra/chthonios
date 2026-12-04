package org.chthonios.iac.conf;

import org.chthonios.iac.model.core.DocumentStore;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.web.context.support.StandardServletEnvironment;

import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.conf.Components.IAC_DOCUMENT_STORES;
import static org.chthonios.core.conf.Properties.IAC_DOCUMENTS_STORE_DEFAULT_MAX_SIZE;

@Configuration
/**
 * Spring {@link org.springframework.context.annotation.Configuration} that reads document store
 * definitions from application properties and exposes them as a named bean map.

 * <p>Discovers all property prefixes matching {@code chthonios.service.iac.document.stores.*} and
 * constructs a map of {@link DocumentStore} configurations,
 * including type, URL, bucket, credentials, and maximum upload size.</p>
 *
 * @since 1.0.0
 */
public class DocumentStoresConf implements EnvironmentAware  {

    private static final Logger logger = LoggerFactory.getLogger(DocumentStoresConf.class);
    private  Environment environment;

    @Value(IAC_DOCUMENTS_STORE_DEFAULT_MAX_SIZE)
    private String defaultMaxSize;

    @Bean(IAC_DOCUMENT_STORES)
    public Map<String, DocumentStore> documentStores() {

        Map<String, Object> properties = new HashMap<>();
        if (environment instanceof StandardServletEnvironment sse) {
            for (PropertySource<?> propertySource: sse.getPropertySources()) {
                if (propertySource instanceof MapPropertySource mps) {
                    properties.putAll(mps.getSource());
                }
            }
        }

        var stores = environment.getProperty("chthonios.service.iac.document.stores","").split(",");
        var documentStores = new HashMap<String,DocumentStore>();
        var defaultStore = new DocumentStore("default");
        defaultStore.setMaxSize(Long.parseLong(defaultMaxSize));

        defaultStore.setType("crdb");
        documentStores.put("default",defaultStore);

        for (String store : stores) {
            if (StringUtils.isNotEmpty(store)){
                var documentStore = new DocumentStore(store);

                documentStore.setMatchPattern(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.pattern",store),store).toString());
                documentStore.setType(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.type",store),"crdb").toString());
                documentStore.setUrl(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.url",store),"").toString());
                documentStore.setKey(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.key",store),"").toString());
                documentStore.setSecret(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.secret",store),"").toString());
                documentStore.setFolder(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.folder",store),store).toString());
                documentStore.setBucket(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.bucket",store),store).toString());
                documentStore.setMaxSize(Long.parseLong(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.max.size",store),defaultMaxSize).toString()));
                documentStore.setRegion(properties.getOrDefault(String.format("chthonios.service.iac.document.stores.%s.region",store),store).toString());

                var headers = new HashMap<String, String>();
                String suffix = String.format("chthonios.service.iac.document.stores.%s.headers.",store);;
                var headerKeys = properties.keySet().stream().filter(key -> key.startsWith(suffix)).toList();
                for (String headerKey : headerKeys) {
                    headers.put(headerKey.replace(suffix,""), properties.getOrDefault(headerKey,"").toString());
                }
                documentStore.setHeaders(headers);

                var parts = new HashMap<String, String>();
                String partsSuffix = String.format("chthonios.service.iac.document.stores.%s.parts.",store);
                headerKeys = properties.keySet().stream().filter(key -> key.startsWith(partsSuffix)).toList();
                for (String headerKey : headerKeys) {
                    parts.put(headerKey.replace(suffix,""), properties.getOrDefault(headerKey,"").toString());
                }
                documentStore.setTextParts(parts);

                documentStores.put(store,documentStore);

            }
        }
        return documentStores;
    }


    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }
}
