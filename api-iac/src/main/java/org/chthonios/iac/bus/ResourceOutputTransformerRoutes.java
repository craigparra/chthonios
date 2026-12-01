package org.chthonios.iac.bus;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.DurationUtils;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceList;
import org.chthonios.iac.model.core.ResourceListSpec;
import org.apache.camel.Exchange;
import org.apache.camel.Expression;
import org.apache.camel.Processor;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

import static org.chthonios.core.conf.Properties.IAC_OUTPUT_TRANSFORMER_ID;
import static org.chthonios.core.conf.Properties.IAC_OUTPUT_TRANSFORMER_URI;
import static org.apache.camel.language.groovy.GroovyLanguage.groovy;
import static org.apache.camel.language.js.JavaScriptExpression.js;
import static org.apache.camel.language.python.PythonExpression.python;


/**
 * Camel route and processor that applies output transformers to an IAC {@link Resource}.
 *
 * <p>Defines the {@code Chthonios IAC Service Output Transformer} direct route. Output transformers
 * are optional lang-prefixed expressions (Groovy, Python, JS, JQ, JSONPath, Simple, or the
 * built-in {@code ctl} formatter) that reshape a resource or resource list for display.
 * Transformers can be scoped to a specific kind ({@code kind=expr}) or applied to all kinds ({@code *=expr}).</p>
 *
 * @since 1.0.0
 */
@Component
public class ResourceOutputTransformerRoutes extends RouteBuilder implements Processor {

    @Value(IAC_OUTPUT_TRANSFORMER_ID)
    private String id;
    @Value(IAC_OUTPUT_TRANSFORMER_URI)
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

    private Map<String, String> transformerMap(List<String> outputTransformers) throws Exception {
        var map = new HashMap<String, String>();
        for (String transformer : outputTransformers) {
            var kind = extractKind(transformer);
            if (StringUtils.isNotEmpty(kind)) {
                map.put(kind, extractKindExpression(kind, transformer));
            } else {
                map.put("*", extractKindExpression(kind, transformer));
            }
        }
        return map;
    }

    private String extractKind(String outputTransformer) throws Exception {
        try {
            if (outputTransformer.indexOf('=') == -1) return null;
            var kind = outputTransformer.trim().substring(0, outputTransformer.indexOf('='));
            if (StringUtils.containsAny(kind, "${}()[]=!><")) return null;
            return kind;
        } catch (Exception e) {
            throw new BadRequestException(String.format("Malformed outputTransformer: %s", outputTransformer));
        }
    }

    private String extractKindExpression(String kind, String outputTransformer) throws Exception {
        try {
            if (StringUtils.isEmpty(kind)) return outputTransformer;
            return outputTransformer.trim().substring(outputTransformer.indexOf('=') + 1);
        } catch (Exception e) {
            throw new BadRequestException(String.format("Malformed outputTransformer: %s", outputTransformer));
        }
    }

    private String extractExpression(String lang, String outputExpression) throws Exception {
        var expression = outputExpression.trim().substring(0, outputExpression.indexOf('(')).toLowerCase().replace(lang, "") + outputExpression.substring(outputExpression.indexOf('('));
        expression = expression.trim();
        if (expression.startsWith("(") && expression.endsWith(")")) {
            expression = expression.substring(1, expression.length() - 1);
        } else {
            throw new BadRequestException(String.format("Malformed expression: %s", outputExpression));
        }
        return expression;
    }

    /**
     * Configures the Camel route for the output transformer endpoint.
     *
     * @throws Exception if route configuration fails
     */
    @Override
    public void configure() throws Exception {
        from(this.uri)
                .id(this.id)
                .description("Chthonios IAC Service Output Transformer")
                .process(this);
    }

    /**
     * Evaluates the appropriate output transformer expression for the resource in the exchange body,
     * selecting the most specific transformer by kind or apiVersion/kind, and sets the result as the body.
     *
     * @param exchange the Camel exchange carrying {@code outputTransformers}, {@code verb}, {@code kind}
     *                 properties and a {@link Resource} body
     * @throws BadRequestException if a transformer expression is malformed
     * @throws Exception           if expression evaluation fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        List<String> outputTransformers = (List<String>)exchange.getProperty("outputTransformers");
        var verb = exchange.getProperty("verb", String.class);
        var kind = exchange.getProperty("kind", String.class);
        var resource = exchange.getIn().getBody(Resource.class);

        var map = outputTransformers != null ? transformerMap(outputTransformers) : new HashMap<String,String>();

        var expressionAsString = map.get("*");
        expressionAsString = map.get(resource.getKind()) != null ? map.get(resource.getKind()) : expressionAsString;
        expressionAsString = map.get(String.format("%s/%s", resource.getApiVersion(), resource.getKind())) != null ? map.get(String.format("%s/%s", resource.getApiVersion(), resource.getKind())) : expressionAsString;

        if (StringUtils.isNotEmpty(expressionAsString)) {
            Expression expression = null;
            try {
                if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("groovy")) {
                    expression = groovy(extractExpression("groovy", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("python")) {
                    expression = python(extractExpression("python", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("js")) {
                    expression = js(extractExpression("js", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("jq")) {
                    expression = jq(extractExpression("jq", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("jsonpath")) {
                    expression = jsonpath(extractExpression("jsonpath", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("simple")) {
                    expression = simple(extractExpression("simple", expressionAsString));
                } else if (StringUtils.isNotEmpty(expressionAsString) && expressionAsString.trim().toLowerCase().startsWith("ctl")) {
                    exchange.getIn().setBody(ctl(resource, extractExpression("ctl", expressionAsString),verb,kind));
                } else {
                    expression = simple(expressionAsString);
                }
            } catch (BadRequestException e) {
                throw e;
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed expression: %s.  Error is:\n %s", expressionAsString, e.getMessage()));
            }


            try {
                if (expression != null) exchange.getIn().setBody(expression.evaluate(exchange, Object.class));
            } catch (Exception e) {
                throw new BadRequestException(String.format("Malformed expression: Error is:\n %s", e.getMessage()));
            }
        }
    }

    /**
     * Applies the built-in {@code ctl} output formatter, producing a tabular
     * {@code NAME / STATUS / AGE} text representation of a resource or resource list.
     *
     * @param resource the resource or resource list to format
     * @param command  the ctl command string (currently unused, reserved for future sub-commands)
     * @param verb     the request verb used to determine single vs. list display
     * @param kind     the resource kind used as the table header prefix
     * @return a formatted string if the input is a list or single-get resource; the original resource otherwise
     */
    public Object ctl(Resource resource, String command, String verb, String kind){
        ResourceList resourceList = null;
        if (resource instanceof ResourceList rl) {
            resourceList = rl;
        } else if (verb.equals("get")) {
            resourceList = new ResourceList();
            resourceList.setSpec(new ResourceListSpec(Collections.singletonList(resource)));
        }
        if (resourceList != null){

            // This is to be extracted in custom expressions
            var k = kind != null ? kind : resource.getKind();
            int maxname = resourceList.getSpec().getItems().stream().mapToInt(i -> i.getMetadata().getName().length()).max().orElse(0);
            String result = String.format ("NAME%sSTATUS          AGE",StringUtils.rightPad("",maxname+k.length()-3+3));
            for (Resource item : resourceList.getSpec().getItems()){
                var name = item.getMetadata().getName();
                var status = Resource.Annotations.getString(item, Resource.Annotations.STATE);
                var createAt = Long.parseLong(Resource.Annotations.getString(item, Resource.Annotations.CREATED_AT));
                var age = DurationUtils.convertToApproximateAge(System.currentTimeMillis()-createAt);
                result = result + String.format ("\n%s/%s%s%s",k,
                        StringUtils.rightPad(name,maxname+3),
                        StringUtils.rightPad(status,16),
                        age
                );
            }
            return result;
        }
        return resource;
    }

    /**
     * Convenience overload that transforms a single resource using a single expression string.
     *
     * @param expression the transformer expression (lang-prefixed or plain)
     * @param resource   the resource to transform
     * @param verb       the request verb propagated to the transformer
     * @return the transformed result
     * @throws Exception if transformation fails
     */
    public Object transform(String expression, Resource resource, String verb) throws Exception {
        return transform(List.of(expression),resource,verb, null);
    }

    /**
     * Convenience overload that transforms a resource with a list of output transformer expressions
     * but without a kind context.
     *
     * @param outputTransformers the list of transformer expressions
     * @param resource           the resource to transform
     * @param verb               the request verb propagated to the transformer
     * @return the transformed result
     * @throws Exception if transformation fails
     */
    public Object transform(List<String> outputTransformers, Resource resource, String verb) throws Exception {
        return transform(outputTransformers,resource,verb, null);
    }

    /**
     * Transforms a resource using the list of output transformer expressions, routing through the
     * Camel output transformer route and returning the result.
     *
     * @param outputTransformers the list of transformer expressions (lang-prefixed or kind-scoped)
     * @param resource           the resource to transform
     * @param verb               the request verb propagated to the transformer
     * @param kind               the resource kind used for kind-scoped transformer selection
     * @return the transformed result
     * @throws Exception if transformation or route invocation fails
     */
    public Object transform(List<String> outputTransformers, Resource resource, String verb, String kind) throws Exception {
        Exchange exchange = this.getProducer().request(uri, new Processor() {
            public void process(Exchange exchange) throws Exception {
                exchange.setProperty("outputTransformers", outputTransformers);
                exchange.setProperty("verb", verb);
                exchange.setProperty("kind", kind);
                exchange.getIn().setBody(resource);
            }
        });
        if (exchange.getException() != null) {
            throw exchange.getException();
        }
        return exchange.getIn().getBody();
    }

}
