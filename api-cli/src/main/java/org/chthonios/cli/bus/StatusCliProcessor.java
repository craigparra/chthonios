package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.chthonios.core.sdk.Health;
import org.chthonios.core.sdk.Versions;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.util.ArrayList;

/**
 * Runs the {@code health} and {@code versions} commands through their clients.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class StatusCliProcessor extends AbstractCliProcessor {

    private final Health health;
    private final Versions versions;

    StatusCliProcessor(Health health, Versions versions) {
        this.health = health;
        this.versions = versions;
    }

    /** Asks a service on the bus to answer. */
    protected Object health(CommandLine.ParseResult parsed, org.chthonios.cli.command.Health command, Object content,
                            Exchange exchange, String channel) throws Exception {
        return formatResult(channel, health.health().getBody());
    }

    /** Lists the running replicas and what each was built from. */
    protected Object versions(CommandLine.ParseResult parsed, org.chthonios.cli.command.Versions command, Object content,
                              Exchange exchange, String channel) throws Exception {
        var replicas = versions.versions(command.audience).getBody();
        if (!isText(command.format())) return replicas;
        if (replicas == null || replicas.isEmpty()) return formatChannelResponse(channel, "No replica answered.");
        var rows = new ArrayList<String[]>();
        rows.add(new String[]{"AUDIENCE", "HOST", "VERSION", "COMMIT", "BUILT"});
        for (var replica : replicas) {
            var build = replica.build();
            rows.add(new String[]{replica.audience(), replica.host(), build.version(), build.commitSha(), build.timestamp()});
        }
        return formatData(channel, ResourceTable.layout(rows));
    }
}
