package org.chthonios.cli.bus;

import org.chthonios.cli.command.console.ctl.Get;
import org.chthonios.cli.command.ctl.Apply;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.sdk.Resources;
import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.util.ArrayList;
import java.util.List;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;


/**
 * CLI processor for the {@code ctl} (control / integration-as-code) command.
 *
 * <p>Handles {@code apply} and {@code get} sub-commands by delegating to the IAC
 * {@link Resources} service adapter.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class CtlCliProcessor extends AbstractCliProcessor {

    @Autowired
    Resources resourceServiceAdapter;

    /**
     * Executes the {@code ctl apply} sub-command to upsert a resource.
     *
     * @param sub      the parsed sub-command result
     * @param apply    the {@code apply} command object
     * @param content  the resource payload (YAML or JSON)
     * @param exchange the Camel exchange used for header propagation
     * @param channel  the target channel
     * @return the resource service response
     * @throws Exception if the apply operation fails
     */
    protected Object execute(CommandLine.ParseResult sub, Apply apply, Object content, Exchange exchange, String channel) throws Exception {
        Object result = "";
        if (apply instanceof Apply) {
            var headers = this.getHeaders(exchange);
            if (StringUtils.isNotBlank(apply.passphrase)) {
                headers.put(IAM_PASSPHRASE, apply.passphrase);
            }
            result = resourceServiceAdapter.insertOrUpdate(headers, new CreateResourcesRequest(content), false).getBody();
        } else {
            result = sub.commandSpec().commandLine().getUsageMessage();
            return formatChannelResponse(channel, result.toString(), true);
        }
        return result;
    }

    /**
     * Executes the {@code ctl get} sub-command to retrieve resources.
     *
     * @param sub      the parsed sub-command result
     * @param get      the {@code get} command object carrying selectors and filters
     * @param content  optional request body content
     * @param exchange the Camel exchange used for header propagation
     * @param channel  the target channel
     * @return the resource query response
     * @throws Exception if the get operation fails
     */
    protected Object execute(CommandLine.ParseResult sub, org.chthonios.cli.command.ctl.Get get, Object content, Exchange exchange, String channel) throws Exception {
        Object result = "";
        String outputFormat = null;
        if (get instanceof Get cget) {
            outputFormat = cget.outputFormat;
        }

        var headers = this.getHeaders(exchange);
        if (StringUtils.isNotEmpty(get.passphrase)) {
            headers.put(IAM_PASSPHRASE, get.passphrase);
        }
        ResourceSelectors resourceSelectors = new ResourceSelectors();
        resourceSelectors.setLabelSelectors(get.selectors);
        resourceSelectors.setFieldSelectors(get.fieldSelectors);
        if (StringUtils.isEmpty(outputFormat) || "text/plain".equals(outputFormat)) {
            resourceSelectors.setOutputTransformers(List.of("ctl(get)"));
        }

        List<Object> results = new ArrayList<>();
        for (int i = 0; i < get.resources.length; i++) {
            String group = null;
            String version = null;
            String apiVersion = null;
            String kind = null;
            String name = null;

            if (StringUtils.isNotEmpty(get.resources[i])) {
                if (StringUtils.countMatches(get.resources[i], "/") == 1 &&
                        !get.resources[i].startsWith("/") &&
                        !get.resources[i].endsWith("/") &&
                        get.resources[i].length() >= 3) {
                    var tuple = StringUtils.split(get.resources[i], "/");
                    kind = tuple[0];
                    name = tuple[1];
                } else if (!get.resources[i].contains("/")) {
                    kind = get.resources[i];
                } else {
                    throw new BadRequestException("Invalid resource path: " + get.resources[i]);
                }
                // if name is specified as the last parameter
                if (StringUtils.isEmpty(name) &&
                        i == get.resources.length - 2 &&
                        StringUtils.isNotEmpty(get.resources[get.resources.length - 1]) &&
                        !get.resources[get.resources.length - 1].contains("/")) {
                    name = get.resources[get.resources.length - 1];
                }

                if (StringUtils.isNotEmpty(kind) &&
                        !get.resources[i].startsWith(",") &&
                        !get.resources[i].endsWith(",") &&
                        !get.resources[i].equals(",")) {

                    for (String k : kind.split(",")) {
                        if (get.allNamespaces) {
                            if (StringUtils.isNotEmpty(name)) {
                                result = resourceServiceAdapter.listKindredResourcesWithName(headers, k, name, resourceSelectors).getBody();
                            } else {
                                result = resourceServiceAdapter.listKindred(headers, k, resourceSelectors).getBody();
                            }
                        } else {
                            if (StringUtils.isNotEmpty(name)) {
                                result = resourceServiceAdapter.get(headers, apiVersion, get.namespace, k, name, resourceSelectors).getBody();
                            } else {
                                result = resourceServiceAdapter.list(headers, apiVersion, get.namespace, k, resourceSelectors).getBody();
                            }
                        }
                        results.add(result);
                    }
                } else {
                    throw new BadRequestException("Invalid resource path: " + get.resources[i]);
                }

            }

        }
        result = results;
        if (StringUtils.isEmpty(outputFormat) || "text/plain".equals(outputFormat)) {
            String[] array = results.stream().map(Object::toString).toArray(String[]::new);
            result = String.join("\n", array);
            // Slack uses code fences for tables. On the web the table is untrusted resource text.
            return formatChannelResponse(channel, result.toString(), "slack".equalsIgnoreCase(channel));
        }
        return result;
    }

}
