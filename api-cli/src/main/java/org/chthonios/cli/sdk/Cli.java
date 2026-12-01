package org.chthonios.cli.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.cli.CliUtils;
import org.chthonios.cli.model.CliRequest;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.AbstractClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.conf.Properties.CLI_QUEUE_URI_SDK;

/**
 * SDK client for executing commands against the Chthonios CLI service over JMS.
 *
 * <p>Sends {@link CliRequest} messages to the CLI
 * JMS queue and returns the response as a {@link org.chthonios.core.model.RemoteExchange}.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class Cli extends AbstractClient {

    @Value(CLI_QUEUE_URI_SDK)
    private String uri;

    /**
     * Executes a CLI command using a pre-parsed argument array.
     *
     * @param args    the CLI argument tokens
     * @param content optional request body content (e.g., file payload)
     * @param headers additional JMS headers to propagate
     * @return the CLI service response
     * @throws Exception if the JMS request fails
     */
    public RemoteExchange<Object> execute(String[] args, Object content, Map<String, String> headers) throws Exception {
        var request = new CliRequest();
        request.setArgs(args);
        request.setContent(content);
        RemoteExchange<CliRequest> remoteExchange = new RemoteExchange<CliRequest>(request);
        remoteExchange.setHeaders(headers);
        return request(remoteExchange, new RemoteExchange<Object>(), new TypeReference<Object>() {
        });
    }

    /**
     * Executes a CLI command by parsing a raw command-line string.
     *
     * @param commandLine the raw command-line string
     * @param headers     additional JMS headers to propagate
     * @return the CLI service response
     * @throws Exception if the JMS request fails
     */
    public RemoteExchange<Object> execute(String commandLine, Map<String, String> headers) throws Exception {
        var request = new CliRequest();
        request.setArgs(CliUtils.parseCommandLine(commandLine));
        request.setContent(null);
        RemoteExchange<CliRequest> remoteExchange = new RemoteExchange<CliRequest>(request);
        remoteExchange.setHeaders(headers);
        return request(remoteExchange, new RemoteExchange<Object>(), new TypeReference<Object>() {
        });
    }

    @Override
    /**
     * Returns the JMS URI of the CLI service queue.
     *
     * @return the configured CLI producer queue URI
     */
    protected String getRemoteUri() {
        return this.uri;
    }
}
