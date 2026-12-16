package org.chthonios.iac.bus;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.sdk.ResourceKnativeEvent;
import org.chthonios.iac.service.publication.ExplicitPublisher;
import org.apache.camel.Exchange;
import org.apache.camel.Expression;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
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
 * Camel route and processor that evaluates multi-language expressions against the resource exchange.
 *
 * <p>Defines the {@code Chthonios IAC Expression Executor} direct route. Supported languages include
 * Groovy, Python, JavaScript, JQ, JSONPath, SpEL, and Camel Simple. Malformed expressions
 * throw {@link BadRequestException}.</p>
 *
 * @since 1.0.0
 */
@Component
public class ExpressionRoutes extends RouteBuilder implements Processor, ApplicationContextAware {

    @Value(IAC_EXPRESSION_ID)
    private String id;
    @Value(IAC_EXPRESSION_URI)
    private String uri;

    @Value(IAC_KNATIVE_PRODUCER_SOURCE)
    /** Knative cloud event source identifier propagated into expression context. */
    protected String cloudEventSource;

    /** Camel producer template used to send to the expression executor route. */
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

    /**
     * {@inheritDoc}
     */
    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    /**
     * Configures the Camel route for the expression executor endpoint.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        from(this.uri)
                .id(this.id)
                .description("Chthonios IAC Expression Executor")
                .process(this);
    }

    /**
     * Evaluates the expression specified in exchange properties ({@code lang} and {@code expression})
     * and sets the result as the exchange body.
     *
     * @param exchange the Camel exchange whose properties carry the language and expression string
     * @throws BadRequestException if the expression is malformed or evaluation fails
     * @throws Exception           if any other processing error occurs
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        var lang = exchange.getProperty("lang", String.class);
        var expressionAsString = exchange.getProperty("expression", String.class);

        if (StringUtils.isNotEmpty(expressionAsString) && StringUtils.isNotEmpty(lang)) {
            Expression expression = null;
            try {
                if (StringUtils.isNotEmpty(expressionAsString) && lang.trim().equalsIgnoreCase("groovy")) {
                    expression = groovy(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("python")) {
                    expression = python(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("js")) {
                    expression = js(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("jq")) {
                    expression = jq(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("jsonpath")) {
                    expression = jsonpath(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("spel")) {
                    expression = spel(expressionAsString);
                } else if (StringUtils.isNotEmpty(expressionAsString) && lang.equalsIgnoreCase("simple")) {
                    expression = simple(expressionAsString);
                } else {
                    expression = simple(expressionAsString);
                }
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed expression: %s.  Error is:\n %s", expressionAsString, e.getMessage()));
            }


            try (var scope = ExplicitPublisher.local(null).activate()) {
                exchange.setProperty("knative", applicationContext.getBean(ResourceKnativeEvent.class));
                exchange.setProperty("cloudEventSource", cloudEventSource);
                exchange.getIn().setBody(expression.evaluate(exchange, Object.class));
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed expression: Error is:\n %s", e.getMessage()));
            }
        }
    }

    /**
     * Synchronously evaluates the given expression against an object by sending to the executor route.
     *
     * @param lang       the language identifier (e.g. {@code groovy}, {@code js}, {@code jq})
     * @param expression the expression string to evaluate
     * @param object     the object to set as the exchange body before evaluation
     * @return the evaluated result
     * @throws Exception if evaluation fails or the expression is malformed
     */
    public Object evaluate(String lang, String expression, Object object) throws Exception {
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
        return exchange.getIn().getBody(Object.class);
    }
}
