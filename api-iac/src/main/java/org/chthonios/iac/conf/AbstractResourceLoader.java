package org.chthonios.iac.conf;

import tools.jackson.core.JsonParser;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceLocalCache;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.apache.commons.lang3.ObjectUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;

@Component
/**
 * Spring component that loads seed IAC resources from YAML classpath files at startup.

 * <p>Reads resource YAML files, applies them via the {@link Resources}
 * client, and ensures the local cache is populated before any routes begin processing requests.
 * Subclasses implement the loading order and file path discovery.</p>
 *
 * @since 1.0.0
 */
public class AbstractResourceLoader {

    private final Logger logger = LoggerFactory.getLogger(AbstractResourceLoader.class);

    @Value("${chthonios.service.iac.cryptograph.super.key:changeit}")
    protected String cryptographSuperKey;

    protected final ResourceLocalCache resourceLocalCache;
    protected final Resources resources;
    private final ObjectMapper objectMapper;
    private final YAMLFactory yamlFactory;

    public AbstractResourceLoader(ResourceLocalCache resourceLocalCache, Resources resources, ObjectMapper objectMapper, YAMLFactory yamlFactory) {
        this.resourceLocalCache = resourceLocalCache;
        this.resources = resources;
        this.objectMapper = objectMapper;
        this.yamlFactory = yamlFactory;
    }

    private Object fromJson(String json) throws Exception {
        return objectMapper.readValue(json, Object.class);
    }

    private List<Object> fromYaml(String yaml) throws Exception {
        JsonParser yamlParser = yamlFactory.createParser(yaml);
        return objectMapper.readValues(yamlParser, Object.class).readAll();
    }

    protected void loadFromJson(Resource resource) throws Exception {
        Object input = fromJson(resource.getContentAsString(StandardCharsets.UTF_8));
        resources.applyResources(input, false);
    }

    protected void loadFromJson(String passphrase, Resource resource) throws Exception {
        Object input = fromJson(resource.getContentAsString(StandardCharsets.UTF_8));
        resources.applyResources(headers(passphrase), new CreateResourcesRequest(input), false);
    }

    protected void loadFromYaml(Resource resource) throws Exception {
        loadFromYaml(resource, false);
    }

    protected void loadFromYaml(Resource resource, boolean ifNotExists) throws Exception {
        Object input = fromYaml(resource.getContentAsString(StandardCharsets.UTF_8));
        resources.applyResources(input, false);
    }

    protected void loadFromYaml(String passphrase, Resource resource) throws Exception {
        loadFromYaml(passphrase, resource, false, null);
    }

    protected void loadFromYaml(String passphrase, Resource resource,boolean ifNotExists) throws Exception {
        loadFromYaml(passphrase, resource, ifNotExists, null);
    }

    protected void loadFromYaml(String passphrase, Resource resource, boolean ifNotExists, String namespace) throws Exception {
        var input = fromYaml(resource.getContentAsString(StandardCharsets.UTF_8));
        if (ifNotExists) {
            if (ObjectUtils.isNotEmpty(input)) {
                var kind = ((Map<String,Object>) input.getFirst()).get("kind").toString();
                var list = namespace == null ?
                        (Map<String,Object>) resources.listKindredResources(headers(passphrase), kind, ResourceSelectors.emptySet(), "0", "1").getBody() :
                        (Map<String,Object>) resources.listResources(headers(passphrase), null, namespace, kind, ResourceSelectors.emptySet(), "0", "1").getBody()
                        ;
                if (ObjectUtils.isNotEmpty(((Map<String,Object>)list.get("spec")).get("items"))) {
                    logger.info("Found existing items for {}, skipping load.", kind);
                    return;
                }
            }
        }
        resources.applyResources(headers(passphrase), new CreateResourcesRequest(input), false);
    }

    protected HashMap<String,String> headers(String passphrase) {
        ThreadLocalState.clear();
        var headers = new HashMap<String,String>();
        headers.put(IAM_PASSPHRASE, passphrase);
        return headers;
    }

}
