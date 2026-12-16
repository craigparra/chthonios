package org.chthonios.iac.bus;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.PredicateBuilder;
import org.apache.camel.builder.RouteBuilder;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.*;
import static org.apache.camel.language.groovy.GroovyLanguage.groovy;
import static org.apache.camel.language.js.JavaScriptExpression.js;
import static org.apache.camel.language.python.PythonExpression.python;
import static org.apache.camel.language.spel.SpelExpression.spel;

/**
 * Camel route and processor that evaluates multi-language boolean predicates against the resource exchange.
 *
 * <p>Defines the {@code Chthonios IAC Predicate Executor} direct route. Supported languages include
 * Groovy, Python, JavaScript, JQ, JSONPath, SpEL, and Camel Simple. The result — {@code true} or
 * {@code false} — is set as the exchange body. Malformed predicates throw {@link BadRequestException}.</p>
 *
 * @since 1.0.0
 */
@Component
public class PredicateRoutes extends RouteBuilder implements Processor, ApplicationContextAware {

    @Value(IAC_PREDICATE_ID)
    private String id;
    @Value(IAC_PREDICATE_URI)
    private String uri;

    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    protected String cloudEventSource;

    protected ProducerTemplate producer;
    private ApplicationContext applicationContext;

    /**
     * Returns the Camel producer template.
     *
     * @return the producer template
     */
    public ProducerTemplate getProducer() {
        return this.producer;
    }

    /**
     * Injects the Camel producer template.
     *
     * @param producer the producer template to set
     */
    @Autowired
    public void setProducer(ProducerTemplate producer) {
        this.producer = producer;
    }

    /** {@inheritDoc} */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    /**
     * Configures the Camel route for the predicate executor endpoint.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        from(this.uri)
                .id(this.id)
                .description("Chthonios IAC Predicate Executor")
                .process(this);
    }

    /**
     * Evaluates the predicate specified in exchange properties ({@code lang} and {@code expression})
     * and sets the boolean result as the exchange body.
     *
     * @param exchange the Camel exchange whose properties carry the language and predicate string
     * @throws BadRequestException if the predicate is malformed or evaluation fails
     * @throws Exception           if any other processing error occurs
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        var lang = exchange.getProperty("lang", String.class);
        var expressionAsString = exchange.getProperty("expression", String.class);
        var predicate = PredicateBuilder.and(constant(true));

        if (StringUtils.isNotEmpty(expressionAsString) && StringUtils.isNotEmpty(lang)) {
            try {
                if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("groovy")) {
                    predicate = PredicateBuilder.and(groovy(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("python")) {
                    predicate = PredicateBuilder.and(python(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("js")) {
                    predicate = PredicateBuilder.and(js(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("jq")) {
                    predicate = PredicateBuilder.and(jq(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("jsonpath")) {
                    predicate = PredicateBuilder.and(jsonpath(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("spel")) {
                    predicate = PredicateBuilder.and(spel(expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("simple")) {
                    predicate = PredicateBuilder.and(simple(expressionAsString));
                } else {
                    predicate = PredicateBuilder.and(simple(expressionAsString));
                }
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed field selector: %s.  Error is:\n %s", expressionAsString, e.getMessage()));
            }

            try (var scope = ExplicitPublisher.local(null).activate()) {
                exchange.setProperty("knative", applicationContext.getBean(ResourceKnativeEvent.class));
                exchange.setProperty("cloudEventSource", cloudEventSource);
                exchange.getIn().setBody(predicate.matches(exchange));
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed field selectors: Error is:\n %s", e.getMessage()));
            }
        }
    }

    /**
     * Synchronously evaluates the given predicate against an object by sending to the executor route.
     *
     * @param lang       the language identifier (e.g. {@code groovy}, {@code jq})
     * @param expression the predicate expression string
     * @param object     the object to set as the exchange body before evaluation
     * @return {@code true} if the predicate matches, {@code false} otherwise
     * @throws Exception if evaluation fails or the expression is malformed
     */
    public boolean matches(String lang, String expression, Object object) throws Exception {
        Exchange exchange = this.getProducer().request(uri, new Processor() {
            public void process(Exchange exchange) throws Exception {
                exchange.setProperty("lang", lang);
                exchange.setProperty("expression", expression);

                exchange.setProperty("applicationContext", applicationContext);
                exchange.setProperty("resourceService", applicationContext.getBean("resourceService"));
                exchange.setProperty("resourceRepository", applicationContext.getBean("resourceRepository"));

                exchange.getIn().setBody(object);
            }
        });
        if (exchange.getException() != null) {
            throw exchange.getException();
        }
        return exchange.getIn().getBody(Boolean.class);
    }
}
