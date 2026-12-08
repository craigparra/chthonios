package org.chthonios.core.sdk;

import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.apache.camel.cluster.CamelClusterService;
import org.apache.camel.component.file.cluster.FileLockClusterView;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ansi.Ansi8BitColor;
import org.springframework.boot.ansi.AnsiOutput;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import static java.lang.String.format;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Runs after Springboot and Camel contexts are complete and ready.   Used by the
 * Health API to detect readiness to accept traffic.</p>
 *
 * @since 1.0.0
 */

@Component
@Order(value=100)
public class Ready implements ApplicationContextAware, CommandLineRunner  {

    Logger logger = LoggerFactory.getLogger(Ready.class);

    @Value(VERSIONS_AUDIENCE) private String audience;
    @Value(VERSIONS_AUDIENCE_INTERNAL) private String audienceInternal;
    @Value(VERSIONS_DEPLOY_IMAGE) private String deployImage;
    @Value(BANNER_MODE) private String bannerMode;
    /** From META-INF/build-info.properties, written by the Maven build; absent when run from IDE-compiled classes. */
    @Autowired private ObjectProvider<BuildProperties> buildProperties;
    /** From git.properties, written by the Maven build; absent without one. */
    @Autowired private ObjectProvider<GitProperties> gitProperties;

    private CamelClusterService camelClusterService;
    private ApplicationContext applicationContext;

    private volatile boolean ready;

    public Ready() {
    }

    /**
     * Checks whether the Chthonios component is ready to accept traffic.
     *
     * @throws ServiceUnavailableException If the component is not yet ready
     */
    public void check () throws ServiceUnavailableException {
        if (!ready) {
            throw new ServiceUnavailableException(format("Chthonios component %s, version (%s) is unavailable.", audience,version()));
        }
    }

    /**
     * Returns whether the Chthonios component has completed startup and is ready.
     *
     * @return {@code true} if the component is ready to accept traffic
     */
    public boolean isReady() {
        return ready;
    }

    /**
     * Sets the readiness state of the Chthonios component.
     *
     * @param ready {@code true} to mark the component as ready
     */
    public void setReady(boolean ready) {
        this.ready = ready;
    }

    /**
     * Blocks until all Camel cluster service namespaces have active members and leader
     * elections are complete. Logs member status for each namespace.
     *
     * @throws Exception If cluster service access fails
     */
    public void awaitLeaderElections() throws Exception {
        var clusterServices = applicationContext.getBeansOfType(CamelClusterService.class).values();
        if (!clusterServices.isEmpty()) {
            camelClusterService = clusterServices.stream().findFirst().get();
            logger.info("Cluster namespaces: {}", camelClusterService.getNamespaces());
            while ( camelClusterService.getNamespaces().stream().anyMatch(ns -> {
                try {
                    return (camelClusterService.getView(ns).getMembers().isEmpty() && !(camelClusterService.getView(ns) instanceof FileLockClusterView)||
                            camelClusterService.getView(ns).getLocalMember() == null && camelClusterService.getView(ns) instanceof FileLockClusterView );
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            })) {
                logger.info("Waiting for active cluster members ...");
                for (String namespace : camelClusterService.getNamespaces()) {
                    camelClusterService.getView(namespace).getMembers().forEach(member -> {
                        logger.info("Active member: {} on service id {} (is leader: {}, is {})", namespace, member.getId(), member.isLeader(), member.isLeader() ? "local" : "remote");
                    });
                }
                Thread.sleep(1000);
            }
            for (String namespace : camelClusterService.getNamespaces()) {
                if (camelClusterService.getView(namespace) instanceof FileLockClusterView) {
                    var member = camelClusterService.getView(namespace).getLocalMember();
                    logger.info("Active member: {} on service id {} (is leader: {}, is {})", namespace, member.getId(), member.isLeader(), member.isLeader() ? "local" : "remote");
                } else {
                    camelClusterService.getView(namespace).getMembers().forEach(member -> {
                        logger.info("Active member: {} on service id {} (is leader: {}, is {})", namespace, member.getId(), member.isLeader(), member.isLeader() ? "local" : "remote");
                    });
                }

            }

        }
     }

    /**
     * The component's version: the Maven build's version with its git commit as build metadata
     * ({@code v0.0.0-RC+57e0b06}, {@code +57e0b06.dirty} for uncommitted changes); otherwise the deployed
     * image's tag ({@code X_CHTH_VERSION_DEPLOY_IMAGE}); otherwise {@code development}.
     */
    private String version(){
        var build = buildProperties.getIfAvailable();
        if (build != null && StringUtils.isNotEmpty(build.getVersion())) {
            var git = gitProperties.getIfAvailable();
            if (git == null || StringUtils.isEmpty(git.getShortCommitId())) {
                return build.getVersion();
            }
            if (!build.getVersion().contains("-")) return "v" + build.getVersion();
            return "v" + build.getVersion() + "+" + git.getShortCommitId() + ("true".equals(git.get("dirty")) ? ".dirty" : "");
        }
        var version = StringUtils.substringAfterLast(deployImage, ":");
        return StringUtils.isNotEmpty(version) ? version : "development";
    }

    private String audience(){
        return StringUtils.isNotEmpty(audience) ? audience : audienceInternal;
    }

    /**
     * Executes after Spring Boot and Camel contexts are fully initialised. Clears thread-local
     * state, awaits leader elections, marks the component as ready, and prints the startup banner.
     *
     * @param args Command-line arguments passed to the application
     * @throws Exception If leader election or banner rendering fails
     */
    @Override
    public void run(String... args) throws Exception {
        ThreadLocalState.clear();
        awaitLeaderElections();
        ready = true;

        String banner = """

                  ___|‾|__ |‾|_|‾|__   ___  _ __ (_) ___  ___\\‾\\‾\\‾\\\s
                 / __| '_ \\| __| '_ \\ / _ \\| '_ \\| |/ _ \\/ __|\\ \\ \\ \\
                | (__| | | | |_| | | | (_) | | | | | (_) \\__ \\/ / / /
                 \\___|_| |_|\\__|_| |_|\\___/|_| |_|_|\\___/|___/_/_/_/\s
                  =================================================
                 """;

        switch (bannerMode.toLowerCase()){
            case "console" :
                // ":: Chthonios ::" in a muted red (xterm 131, #af5f5f), when the console takes ANSI colour
                // (spring.output.ansi.enabled); AnsiOutput resets the colour after it.
                System.out.println(format(banner+"\n %s %s :: (%s)\n",
                        AnsiOutput.toString(Ansi8BitColor.foreground(131), ":: Chthonios ::"), audience(), version()));
                break;
            case "log" :
                logger.info("{}\n :: Chthonios :: {} :: ({})\n", banner, audience(), version());
                break;
        }

        logger.info("Chthonios component {}, version ({}) is ready.", audience(), version());
    }

    /**
     * {@inheritDoc}
     *
     * @param applicationContext The Spring application context
     */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }
}
