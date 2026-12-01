package org.chthonios.iac.conf;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;

import static org.chthonios.core.conf.Components.*;

@Configuration
/**
 * Spring {@link org.springframework.context.annotation.Configuration} that registers
 * Thymeleaf template engines for the IAC template resource kind.

 * <p>Provides three named {@link org.thymeleaf.spring6.SpringTemplateEngine} beans for text,
 * HTML, and JavaScript template modes, each backed by a string-based template resolver so that
 * templates can be stored as resource spec content rather than classpath files.</p>
 *
 * @since 1.0.0
 */
public class TemplateConf {

    @Bean
    public ResourceBundleMessageSource messageSource() {
        final ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("messages.properties");
        return messageSource;
    }

    @Bean(IAC_TEMPLATE_ENGINE_TEXT)
    public SpringTemplateEngine textTemplateEngine() {
        SpringTemplateEngine templateEngine = new SpringTemplateEngine();
        templateEngine.addTemplateResolver(textStringTemplateResolver());
        templateEngine.setTemplateEngineMessageSource(messageSource());
        return templateEngine;
    }

    @Bean(IAC_TEMPLATE_ENGINE_HTML)
    public SpringTemplateEngine htmlTemplateEngine() {
        SpringTemplateEngine templateEngine = new SpringTemplateEngine();
        templateEngine.addTemplateResolver(htmlStringTemplateResolver());
        templateEngine.setTemplateEngineMessageSource(messageSource());
        return templateEngine;
    }

    @Bean(IAC_TEMPLATE_ENGINE_JS)
    public SpringTemplateEngine jsTemplateEngine() {
        SpringTemplateEngine templateEngine = new SpringTemplateEngine();
        templateEngine.addTemplateResolver(jsStringTemplateResolver());
        templateEngine.setTemplateEngineMessageSource(messageSource());
        return templateEngine;
    }

    private StringTemplateResolver textStringTemplateResolver() {
        final StringTemplateResolver templateResolver = new StringTemplateResolver();
        templateResolver.setTemplateMode(TemplateMode.TEXT);
        templateResolver.setCacheable(false);
        return templateResolver;
    }

    private StringTemplateResolver htmlStringTemplateResolver() {
        final StringTemplateResolver templateResolver = new StringTemplateResolver();
        templateResolver.setTemplateMode(TemplateMode.HTML);
        templateResolver.setCacheable(false);
        return templateResolver;
    }

    private StringTemplateResolver jsStringTemplateResolver() {
        final StringTemplateResolver templateResolver = new StringTemplateResolver();
        templateResolver.setTemplateMode(TemplateMode.JAVASCRIPT);
        templateResolver.setCacheable(false);
        return templateResolver;
    }
}
