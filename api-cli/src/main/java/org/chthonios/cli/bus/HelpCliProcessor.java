package org.chthonios.cli.bus;

import io.micrometer.common.util.StringUtils;
import org.springframework.stereotype.Component;
import picocli.CommandLine;
import picocli.CommandLine.HelpCommand;

import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;

/**
 * CLI processor for the built-in {@code help} command.
 *
 * <p>Executes the picocli help command and returns the usage text
 * formatted for the requesting channel.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class HelpCliProcessor extends AbstractCliProcessor {

    /**
     * Executes the picocli help command and returns formatted output.
     *
     * @param commandLine  the root picocli command line instance
     * @param out          the output writer
     * @param err          the error writer
     * @param args         the original CLI arguments
     * @param outputStream the byte array output stream capturing command output
     * @param help         the picocli help command instance
     * @param channel      the target channel
     * @return the help text formatted for the channel
     * @throws Exception if help execution fails
     */
    protected Object execute(CommandLine commandLine, PrintWriter out, PrintWriter err, String[] args, ByteArrayOutputStream outputStream, HelpCommand help, String channel) throws Exception {
        commandLine.execute(args);
        var output = outputStream.toString();
        return formatChannelResponse(channel, StringUtils.isNotEmpty(output) ? output : "No sub-command help found.", true);
    }
}
