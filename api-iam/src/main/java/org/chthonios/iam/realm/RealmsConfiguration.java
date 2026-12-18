package org.chthonios.iam.realm;

import com.github.benmanes.caffeine.cache.Ticker;
import org.chthonios.iam.realm.access.AccessService;
import org.chthonios.iam.realm.access.ApplicationCatalog;
import org.chthonios.iam.realm.access.TargetPolicy;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.ProviderAdmission;
import org.chthonios.iam.realm.user.UserSourceFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAM;
import static org.chthonios.core.conf.Properties.AUDIENCE_USER;
import static org.chthonios.core.conf.Properties.BASE_URL;
import static org.chthonios.core.conf.Properties.IAC_API_PATH;
import static org.chthonios.core.conf.Properties.IAC_BASE_URL;
import static org.chthonios.core.conf.Properties.IAC_CLIENT_ID;
import static org.chthonios.core.conf.Properties.IAM_API_PATH;

/**
 * Builds the realms at start-up, so a mistake in their settings stops IAM from starting.
 *
 * @since 1.0.0
 */
@Configuration
@EnableConfigurationProperties(RealmProperties.class)
public class RealmsConfiguration {

    /** @return the time source for interactive IAM grants and sessions */
    @Bean
    public Clock iamBrowserClock() {
        return Clock.systemUTC();
    }

    /**
     * @param iamAudience the audience of IAM
     * @param iacAudience the audience of IAC
     * @param userAudience the audience of the user directory
     * @return what the default realm's users are granted unless its settings say otherwise
     */
    @Bean
    public ShippedGrants shippedGrants(@Value(AUDIENCE_IAM) String iamAudience,
                                       @Value(AUDIENCE_IAC) String iacAudience,
                                       @Value(AUDIENCE_USER) String userAudience) {
        return new ShippedGrants(iamAudience, iacAudience, userAudience);
    }

    /**
     * @param properties the realm settings
     * @param factories  the suppliers of the sources a realm may name besides {@code file}
     * @param shipped    the default realm's grants when its settings hold none
     * @param commonBase the public base shared by both services, if set
     * @param apiPath    the configured IAM service path
     * @param environment active deployment profiles
     * @return every realm this instance serves
     */
    @Bean
    public Realms realms(RealmProperties properties, ObjectProvider<UserSourceFactory> factories,
                         ShippedGrants shipped, @Value(BASE_URL) String commonBase,
                         @Value(IAM_API_PATH) String apiPath, Environment environment) {
        String[] active = environment.getActiveProfiles();
        RealmFactory.validateProviders(properties, active.length == 0 ? environment.getDefaultProfiles() : active);
        return new RealmFactory(properties, factories.orderedStream().toList(), shipped).build(commonBase, apiPath);
    }

    /**
     * @param properties the configured application registrations
     * @param realms     the realms available to applications
     * @param commonBase the public base shared by both services, if set
     * @param iacBase    the explicit public IAC root, if set
     * @param iacPath    the configured IAC service path
     * @param audience   the IAC audience for a single installation
     * @param machine    the existing IAC confidential client ID, if set
     * @return the logical applications served by these realms, with the implicit IAC application unless an
     *         application with IAC scopes is declared
     */
    @Bean
    public ApplicationCatalog applicationCatalog(RealmProperties properties, Realms realms,
                                                 @Value(BASE_URL) String commonBase, @Value(IAC_BASE_URL) String iacBase,
                                                 @Value(IAC_API_PATH) String iacPath, @Value(AUDIENCE_IAC) String audience,
                                                 @Value(IAC_CLIENT_ID) String machine) {
        Set<String> names = realms.all().stream().map(Realm::name).collect(Collectors.toUnmodifiableSet());
        if (!ApplicationCatalog.keepsImplicit(properties.applications())) {
            return new ApplicationCatalog(properties.applications(), names);
        }
        // Existing installations may set only the IAM root. Use its origin, without reusing IAM's service path.
        String base = commonBase.isBlank()
                ? URI.create(realms.find(RealmFactory.DEFAULT_REALM).orElseThrow().issuer()).resolve("/").toString()
                : commonBase;
        String root = iacBase.isBlank() ? RealmFactory.serviceRoot(base, iacPath) : iacBase;
        Map<String, RealmProperties.ApplicationSettings> settings = new LinkedHashMap<>();
        settings.put(ApplicationCatalog.DEFAULT_APPLICATION, new RealmProperties.ApplicationSettings(root, audience,
                machine.isBlank() ? ApplicationCatalog.DEFAULT_APPLICATION : machine, names, true));
        settings.putAll(properties.applications());
        return new ApplicationCatalog(settings, names);
    }

    /**
     * @param properties the realm settings, for how long groups are kept
     * @param clock time source for evidence deadlines
     * @param admission resolver for external sign-ins
     * @return the finder of users' groups
     */
    @Bean
    public GroupService groupService(RealmProperties properties, @Qualifier("iamBrowserClock") Clock clock,
                                     ObjectProvider<ProviderAdmission> admission) {
        return new GroupService(properties.groupsCacheTtl(), GroupService.DEFAULT_MAX_GROUP_NAMES,
                Ticker.systemTicker(), clock, version -> admission.getObject().resolve(version));
    }

    /**
     * @param shipped the original service audiences
     * @param catalog the registered browser applications
     * @param properties the realm settings to validate
     * @return the audience policy for every realm
     */
    @Bean
    public TargetPolicy targetPolicy(ShippedGrants shipped, ApplicationCatalog catalog, RealmProperties properties) {
        TargetPolicy targets = new TargetPolicy(shipped, catalog.iacAudiences());
        catalog.requireOwnAudiences(targets);
        RealmFactory.validateTargets(properties, targets);
        return targets;
    }

    /**
     * @param targets the audience policy
     * @param groups the finder of users' groups
     * @return the decider of tokens' audiences and scopes
     */
    @Bean
    public AccessService accessService(GroupService groups, TargetPolicy targets) {
        return new AccessService(groups, targets);
    }
}
