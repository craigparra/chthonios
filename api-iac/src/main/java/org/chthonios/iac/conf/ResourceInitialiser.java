package org.chthonios.iac.conf;

import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.sdk.Ready;
import org.chthonios.datastore.sdk.Datastore;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.ResourceLocalCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import static org.chthonios.core.conf.Properties.CHTHONIOS_PASSPHRASE;
import static org.chthonios.core.conf.Properties.IAC_PRIMED;

/**
 * Primes an empty IAC database with the {@code chthonios} Cryptograph and the core resources.
 *
 * <p>Runs once the application has started, after Flyway has migrated the schema and before {@link Ready}
 * reports the component ready. If the {@code chthonios} Cryptograph already exists the database is
 * considered primed and it does nothing.</p>
 *
 * <p>Otherwise it creates the Cryptograph with {@code chthonios.passphrase} (environment
 * {@code CHTHONIOS_PASSPHRASE}). When none is configured, it generates one from four datastore mnemonics
 * and logs it once. It then loads the primer resources from {@code org/chthonios/iac/<kind>/*.yaml} on the
 * classpath, kind by kind in {@link #PRIMER_KINDS} order, and files alphabetically within a kind.</p>
 *
 * <p>With {@code chthonios.service.iac.primed} the database already holds those resources and its roles, so it creates
 * only the Cryptograph. It refuses to start without a passphrase, or without role bindings, because a server without
 * roles is open.</p>
 *
 * @since 1.0.0
 */
@Component
@Order(50)
public class ResourceInitialiser extends AbstractResourceLoader implements CommandLineRunner {

    /** Name of the global Cryptograph whose key is the Chthonios passphrase. */
    public static final String CRYPTOGRAPH_NAME = "chthonios";

    /** Primer resource folders under {@code org/chthonios/iac/}, in load order. */
    public static final List<String> PRIMER_KINDS = List.of(
            "api-group",
            "resource-schema",
            "namespace",
            "aliases",
            "resource-log-policy",
            "resource-index-policy",
            "role",
            "role-binding");

    private static final String PRIMER_LOCATION = "classpath*:org/chthonios/iac/%s/*.yaml";
    private static final int GENERATED_MNEMONICS = 4;

    private final Logger logger = LoggerFactory.getLogger(ResourceInitialiser.class);

    private final Ready ready;
    private final Datastore datastore;
    private final RootCryptograph root;
    private final boolean primed;
    private final PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

    @Value(CHTHONIOS_PASSPHRASE)
    private String passphrase;

    /** Creates the initialiser that loads the built-in resources at startup. */
    public ResourceInitialiser(ResourceLocalCache resourceLocalCache, Resources resources, ObjectMapper objectMapper, YAMLFactory yamlFactory,
                               Ready ready, Datastore datastore, RootCryptograph root, @Value(IAC_PRIMED) boolean primed) {
        super(resourceLocalCache, resources, objectMapper, yamlFactory);
        this.ready = ready;
        this.datastore = datastore;
        this.root = root;
        this.primed = primed;
    }

    @Override
    public void run(String... args) throws Exception {
        // events raised while priming go to leader-elected watchers: wait for the leaders first
        ready.awaitLeaderElections();

        var existing = resourceLocalCache.getCryptograph(CRYPTOGRAPH_NAME);
        if (existing != null) {
            return;
        }
        if (primed) {
            finishPrimed();
            return;
        }

        var generated = StringUtils.isEmpty(passphrase);
        var key = generated ? generatePassphrase() : passphrase;

        logger.info("Initialising new default server.");

        createCryptograph(key);
        for (var kind : PRIMER_KINDS) {
            loadKind(key, kind);
        }
        resourceLocalCache.clear();
        logger.info("Initialise complete.");

        if (generated) {
            logger.warn("""


                    Generated Chthonios passphrase: {}

                    It is the key of the root {} Cryptograph and is not shown again. Set CHTHONIOS_PASSPHRASE
                    (chthonios.passphrase) in production.
                    
                    Add RBAC roles and role bindings to secure the service.
                    """, key, CRYPTOGRAPH_NAME);
        }
    }

    private void finishPrimed() throws Exception {
        if (StringUtils.isBlank(passphrase)) {
            throw new IllegalStateException("chthonios.service.iac.primed is set, but chthonios.passphrase is empty.");
        }
        if (resourceLocalCache.getRoleBindingsKindXRefMap().isEmpty()) {
            throw new IllegalStateException("chthonios.service.iac.primed is set, but the database has no role bindings.");
        }
        root.create(passphrase);
        resourceLocalCache.clear();
        logger.info("Created the {} Cryptograph in a primed database.", CRYPTOGRAPH_NAME);
    }

    private String generatePassphrase() throws Exception {
        var words = new ArrayList<String>();
        for (int i = 0; i < GENERATED_MNEMONICS; i++) {
            words.add(datastore.mnemonic(null).getBody());
        }
        return String.join("-", words);
    }

    private void createCryptograph(String key) throws Exception {
        resources.insertOrUpdate(headers(key),
                new CreateResourcesRequest(RootCryptograph.cryptograph(key)),
                false);
    }

    private void loadKind(String key, String kind) throws Exception {
        var files = Arrays.stream(resolver.getResources(String.format(PRIMER_LOCATION, kind)))
                .sorted(Comparator.comparing(Resource::getFilename))
                .toList();
        var items = new ArrayList<Object>();
        for (var file : files) {
            items.addAll(fromYaml(file.getContentAsString(StandardCharsets.UTF_8)));
        }
        if (items.isEmpty()) {
            return;
        }
        logger.info("Initialiser: loading {} {} resource(s) from {}.", items.size(), kind,
                files.stream().map(Resource::getFilename).collect(Collectors.joining(", ")));
        resources.insertOrUpdate(headers(key), new CreateResourcesRequest(items), false);
    }
}
