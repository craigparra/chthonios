package org.chthonios.iac.bus;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.PredicateBuilder;
import org.apache.camel.builder.RouteBuilder;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Properties.IAC_FIELD_SELECTORS_ID;
import static org.chthonios.core.conf.Properties.IAC_FIELD_SELECTORS_URI;
import static org.apache.camel.language.groovy.GroovyLanguage.groovy;
import static org.apache.camel.language.js.JavaScriptExpression.js;
import static org.apache.camel.language.python.PythonExpression.python;

/**
 * Camel route and processor that applies field selectors to an IAC {@link Resource}.
 *
 * <p>Defines the {@code Chthonios IAC Service Field Selectors} direct route. Field selectors
 * are lang-prefixed expressions (e.g. {@code groovy(...)}, {@code jq(...)}) that are
 * AND-combined into a single predicate and evaluated against the exchange body resource.
 * The boolean result is set back on the exchange body.</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceFieldSelectorRoutes extends RouteBuilder implements Processor {

    @Value(IAC_FIELD_SELECTORS_ID)
    private String id;
    @Value(IAC_FIELD_SELECTORS_URI)
    private String uri;

    protected ProducerTemplate producer;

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
     * Configures the Camel route for the field selector endpoint.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        from(this.uri)
                .id(this.id)
                .description("Chthonios IAC Service Field Selectors")
                .process(this);
    }

    /**
     * Evaluates all field selectors from the exchange property {@code resourceSelectors} against
     * the exchange body, AND-combining the predicates, and sets the boolean result as the body.
     *
     * @param exchange the Camel exchange carrying the {@code resourceSelectors} property and resource body
     * @throws BadRequestException if any field selector is malformed
     * @throws Exception           if predicate evaluation fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        var resourceSelectors = exchange.getProperty("resourceSelectors", ResourceSelectors.class);
        var fieldSelectors = resourceSelectors.getFieldSelectors();
        var predicate = PredicateBuilder.and(constant(true));

        if (ObjectUtils.isNotEmpty(fieldSelectors)) {
            for (var fieldSelector : fieldSelectors) {
                try {
                    if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("groovy")) {
                        predicate = PredicateBuilder.and(groovy(extractExpression("groovy", fieldSelector)));
                    } else if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("python")) {
                        predicate = PredicateBuilder.and(python(extractExpression("python", fieldSelector)));
                    } else if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("js")) {
                        predicate = PredicateBuilder.and(js(extractExpression("js", fieldSelector)));
                    } else if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("jq")) {
                        predicate = PredicateBuilder.and(jq(extractExpression("jq", fieldSelector)));
                    } else if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("jsonpath")) {
                        predicate = PredicateBuilder.and(jsonpath(extractExpression("jsonpath", fieldSelector)));
                    } else if (StringUtils.isNotEmpty(fieldSelector) && fieldSelector.trim().toLowerCase().startsWith("simple")) {
                        predicate = PredicateBuilder.and(simple(extractExpression("simple", fieldSelector)));
                    } else {
                        predicate = PredicateBuilder.and(simple(fieldSelector));
                    }
                } catch (BadRequestException e) {
                    throw e;
                } catch (Exception e) {
                    throw new BadRequestException(String.format("Malformed field selector: %s.  Error is:\n %s", fieldSelector, e.getMessage()));
                }
            }

            try {
                exchange.getIn().setBody(predicate.matches(exchange));
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed field selectors: Error is:\n %s", e.getMessage()));
            }
        } else {
            exchange.getIn().setBody(true);
        }

    }

    /**
     * Extracts the raw expression string from a lang-prefixed field selector token.
     *
     * @param lang          the language prefix to strip (e.g. {@code groovy})
     * @param fieldSelector the full field selector token (e.g. {@code groovy(body.name == 'x')})
     * @return the bare expression string without the lang prefix or surrounding parentheses
     * @throws BadRequestException if the field selector syntax is malformed
     * @throws Exception           if extraction fails
     */
    private String extractExpression(String lang, String fieldSelector) throws Exception {
        var expression = fieldSelector.trim().substring(0, fieldSelector.indexOf('(')).toLowerCase().replace(lang, "") + fieldSelector.substring(fieldSelector.indexOf('('));
        expression = expression.trim();
        if (expression.startsWith("(") && expression.endsWith(")")) {
            expression = expression.substring(1, expression.length() - 1);
        } else {
            throw new BadRequestException(String.format("Malformed field selector: %s", fieldSelector));
        }
        return expression;
    }

    /**
     * Synchronously evaluates all field selectors in {@code resourceSelectors} against the given
     * {@link Resource} by sending to the field selector route.
     *
     * @param resourceSelectors the selectors containing field selector expressions
     * @param resource          the resource to evaluate against
     * @return {@code true} if all field selectors match, {@code false} otherwise
     * @throws Exception if evaluation fails or a selector is malformed
     */
    public boolean matches(ResourceSelectors resourceSelectors, Resource resource) throws Exception {
        Exchange exchange = this.getProducer().request(uri, exchange1 -> {
            exchange1.setProperty("resourceSelectors", resourceSelectors);
            exchange1.getIn().setBody(resource);
        });
        if (exchange.getException() != null) {
            throw exchange.getException();
        }
        return exchange.getIn().getBody(Boolean.class);
    }
}
