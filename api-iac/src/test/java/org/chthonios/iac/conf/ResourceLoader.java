package org.chthonios.iac.conf;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.CryptographSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceLocalCache;

import org.apache.camel.cluster.CamelClusterService;
import org.apache.camel.component.file.cluster.FileLockClusterView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

@Component("ResourceLoader")
public class ResourceLoader extends AbstractResourceLoader implements CommandLineRunner {

    private final Logger logger = LoggerFactory.getLogger(ResourceLoader.class);
    private final CamelClusterService camelClusterService;

    @Value("classpath:rbac/roles.yaml")
    Resource roles;
    @Value("classpath:rbac/role-bindings.yaml")
    Resource roleBindings;

    @Value("classpath:core/aliases.yaml")
    private Resource aliases;
    @Value("classpath:core/api-groups.yaml")
    private Resource apiGroups;
    @Value("classpath:core/namespaces.yaml")
    private Resource namespaces;
    @Value("classpath:core/resource-schemas.yaml")
    private Resource resourceSchemas;
    @Value("classpath:core/resource-log-policies.yaml")
    private Resource resourceLogPolicies;

    @Value("classpath:core/resource-index-policies.yaml")
    private Resource resourceIndexPolicies;

    @Value("classpath:examples/documents.yaml")
    private Resource documents;
    @Value("classpath:examples/Routes.yaml")
    private Resource routeExamples;
    @Value("${JASYPT_ENCRYPTOR_PASSWORD:changeit}")
    private String jasyptEncryptorPassword;
    private volatile boolean isStarted = false;
    private volatile boolean isFailed = false;

    public ResourceLoader(ResourceLocalCache resourceLocalCache, Resources resources, ObjectMapper objectMapper, YAMLFactory yamlFactory, CamelClusterService camelClusterService) {
        super(resourceLocalCache, resources, objectMapper, yamlFactory);
        this.camelClusterService = camelClusterService;
    }

    public boolean isStarted() {
        return isStarted;
    }

    public void awaitLeaderElections() throws Exception {
        logger.info("Cluster namespaces: {}", camelClusterService.getNamespaces());
        while ( camelClusterService.getNamespaces().stream().anyMatch(ns -> {
            try {
                return (camelClusterService.getView(ns).getMembers().isEmpty() && !(camelClusterService.getView(ns) instanceof FileLockClusterView)||
                        camelClusterService.getView(ns).getLocalMember() == null && camelClusterService.getView(ns) instanceof FileLockClusterView );
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        })) {
            logger.info("Waiting for all active cluster members...");
            for (String namespace : camelClusterService.getNamespaces()) {
                camelClusterService.getView(namespace).getMembers().forEach(member -> {
                    logger.info("Active member: {} (is leader: {})", namespace, member.isLeader());
                });
            }
            Thread.sleep(1000);
        }
        for (String namespace : camelClusterService.getNamespaces()) {
            if (camelClusterService.getView(namespace) instanceof FileLockClusterView) {
                    logger.info("Active member: {} (is leader: {})", namespace,camelClusterService.getView(namespace).getLocalMember().isLeader());
            } else {
                camelClusterService.getView(namespace).getMembers().forEach(member -> {
                    logger.info("Active member: {} (is leader: {})", namespace, member.isLeader());
                });
            }

        }
    }

    public void awaitStarted() throws Exception {
        while (!isStarted && !isFailed) {
            Thread.onSpinWait();
        }

        if (isFailed) {
            throw new RuntimeException("Resource loading failed to start in another (possibly remote) thread.");
        }
    }

    public void load() throws Exception {
        awaitLeaderElections();

        logger.info("Startup: resource loading started.");

        try {
            loadSuperCryptograph();

            loadFromYaml(cryptographSuperKey, apiGroups);
            loadFromYaml(cryptographSuperKey, resourceSchemas);
            loadFromYaml(cryptographSuperKey, namespaces);
            loadFromYaml(cryptographSuperKey, aliases);
            loadFromYaml(cryptographSuperKey, resourceLogPolicies);
            loadFromYaml(cryptographSuperKey, resourceIndexPolicies);

            // Load RBAC
            loadFromYaml(cryptographSuperKey, roles);
            loadFromYaml(cryptographSuperKey, roleBindings, true);


            resourceLocalCache.clear();
        } catch (Exception e) {
            this.isFailed = true;
            logger.info("Startup: resource loading failed.");
            throw new RuntimeException(e);
        }

        this.isStarted = true;
        logger.info("Startup: resource loading completed.");
    }

    private void loadSuperCryptograph() throws Exception {
        resources.applyResources(headers(cryptographSuperKey),
                new CreateResourcesRequest(
                        new Cryptograph(
                                new ResourceMetadata("super", null),
                                new CryptographSpec(cryptographSuperKey, jasyptEncryptorPassword, jasyptEncryptorPassword, 1)
                        )
                ),
                false
        );
    }

    private void loadRoutes() throws Exception {
        loadFromYaml(routeExamples);
    }

    private void loadDocuments() throws Exception {
        loadFromYaml(documents);
    }

    @Override
    public void run(String... args) throws Exception {
       load();
    }
}
