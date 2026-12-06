package org.chthonios.ldap.conf;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.ResourceLoaderAware;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.chthonios.core.conf.Properties.LDAP_EMBEDDED_LDIF;
import static org.chthonios.core.conf.Properties.LDAP_EMBEDDED_LDIF_DEFAULT;
import static org.chthonios.core.conf.Properties.PROFILE_EMBEDDED;

/**
 * Seeds the embedded LDAP directory's LDIF file on first start.
 *
 * <p>Spring Boot's embedded LDAP server loads {@code spring.ldap.embedded.ldif} when it starts, and
 * silently starts an empty directory when that resource is missing. When the location is a
 * {@code file:} that does not exist yet (the {@code standalone} profile's
 * {@code ${chthonios.home}/data/ldif/1/chthonios.ldif}), this copies the bundled default
 * ({@value org.chthonios.core.conf.Properties#LDAP_EMBEDDED_LDIF_DEFAULT}) there first. An existing
 * file is never touched, so edits to it are kept. Other locations, such as the {@code in-memory}
 * profile's {@code classpath:} default, are left alone.</p>
 *
 * <p>It is a {@link BeanFactoryPostProcessor} so that it runs before any bean, including the embedded
 * directory server, is created.</p>
 *
 * @since 1.0.0
 */
@Component
@Profile(PROFILE_EMBEDDED)
public class LdifInitialiser implements BeanFactoryPostProcessor, EnvironmentAware, ResourceLoaderAware {

    private static final Logger logger = LoggerFactory.getLogger(LdifInitialiser.class);
    private static final String FILE_PREFIX = "file:";

    private Environment environment;
    private ResourceLoader resourceLoader;

    @Override
    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void setResourceLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    @Override
    public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) {
        String location = this.environment.resolvePlaceholders(LDAP_EMBEDDED_LDIF);
        if (!location.startsWith(FILE_PREFIX)) {
            return;
        }
        seed(Path.of(location.substring(FILE_PREFIX.length())));
    }

    /**
     * Copies the bundled default LDIF to {@code target} when no file exists there.
     *
     * @param target the LDIF file the embedded directory loads
     */
    void seed(Path target) {
        if (Files.exists(target)) {
            return;
        }
        Resource source = this.resourceLoader.getResource(LDAP_EMBEDDED_LDIF_DEFAULT);
        try (InputStream in = source.getInputStream()) {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.copy(in, target);
            logger.info("Seeded the embedded LDAP directory: copied {} to {}.", LDAP_EMBEDDED_LDIF_DEFAULT, target);
        } catch (IOException e) {
            throw new UncheckedIOException("Unable to seed the LDIF file " + target, e);
        }
    }
}
