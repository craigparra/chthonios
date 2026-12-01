package org.chthonios.cli.bus;

import org.chthonios.cli.command.Jwt;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

/**
 * CLI processor for the {@code jwt} (JSON Web Token) command.
 *
 * <p>Currently returns the usage message; JWT issuance and verification
 * are reserved for a future implementation.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class JwtCliProcessor extends AbstractCliProcessor {

    /**
     * Executes the {@code jwt} command.
     *
     * @param sub     the parsed sub-command result
     * @param jwt     the {@code jwt} command object
     * @param content optional request content (unused)
     * @param channel the target channel
     * @return the usage message for the jwt command
     * @throws Exception if processing fails
     */
    protected Object execute(CommandLine.ParseResult sub, Jwt jwt, Object content, String channel) throws Exception {
        String result = "";
        result = sub.commandSpec().commandLine().getUsageMessage();
        return formatChannelResponse(channel, result);
    }
}
