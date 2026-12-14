package org.chthonios.cli.bus;

import org.chthonios.cli.command.*;
import tools.jackson.core.type.TypeReference;
import org.chthonios.cli.command.*;
import org.chthonios.cli.command.console.ConsoleCli;
import org.chthonios.cli.command.ctl.Apply;
import org.chthonios.cli.command.ctl.Get;
import org.chthonios.cli.command.slack.SlackCli;
import org.chthonios.cli.command.web.WebCli;
import org.chthonios.cli.model.CliRequest;
import org.chthonios.cli.style.HtmlStyle;
import org.chthonios.cli.style.MrkdwnStyle;
import org.chthonios.core.lang.RemoteException;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.util.Locale;

import static org.chthonios.core.bus.Headers.CLI_ARGS;
import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.bus.Headers.CLI_COMMAND_LINE;
import static org.chthonios.core.conf.Components.CLI_PROCESSOR;

/**
 * Primary Camel processor for the Chthonios CLI service.
 *
 * <p>Receives a {@link CliRequest} from the JMS queue,
 * dispatches it to the appropriate channel's command tree (console, Slack, or web) via
 * picocli, and delegates execution to the relevant sub-processor.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component(value = CLI_PROCESSOR)
public class CliProcessor extends AbstractCliProcessor implements Processor {

    Logger logger = LoggerFactory.getLogger(CliProcessor.class);

    @Autowired
    HelpCliProcessor helpCliProcessor;
    @Autowired
    EncryptionCliProcessor encryptionCliProcessor;
    @Autowired
    JwtCliProcessor jwtCliProcessor;
    @Autowired
    CtlCliProcessor ctlCliProcessor;

    @Value("classpath:examples/profile-1.json")
    Resource resourceProfile1;

    @Value("classpath:examples/directory-1.json")
    Resource resourceDirectory1;

    /**
     * Processes an incoming CLI request from the Camel exchange.
     *
     * <p>Deserialises the exchange body into a {@code CliRequest}, invokes
     * {@link #execute(Exchange, String[], Object)}, and writes the result back.
     *
     * @param exchange the Camel exchange carrying the serialised {@code CliRequest}
     * @throws Exception if processing fails
     */
    public void process(Exchange exchange) throws Exception {

        try {
            var request = getBody(exchange, new TypeReference<CliRequest>() {});
            var result = this.execute(exchange, request.getArgs(), request.getContent());
            setBody(exchange, result);
        } finally {
            // Camel reuses the request message for the reply, including on a command failure.
            exchange.getMessage().getHeaders().keySet().removeIf(name -> {
                String key = name.toLowerCase(Locale.ROOT);
                return key.startsWith(CLI_ARGS) || key.equals(CLI_COMMAND_LINE)
                        || key.contains("secret") || key.contains("password") || key.contains("passphrase")
                        || key.contains("authorization") || key.endsWith("-token") || key.startsWith("x-chth-iam-auth-");
            });
        }
    }

    /**
     * Dispatches the parsed CLI arguments to the appropriate command tree and processor.
     *
     * <p>Builds the correct picocli {@code CommandLine} instance for the channel,
     * parses the arguments, and routes to the relevant sub-processor based on the
     * matched sub-command type.
     *
     * @param exchange the Camel exchange (used for header propagation)
     * @param args     the CLI argument tokens to parse
     * @param content  optional request body content (e.g., file payload)
     * @return the formatted response for the channel
     * @throws Exception if dispatch or execution fails
     */
    public Object execute(Exchange exchange, String[] args, Object content) throws Exception {
        ConsoleCli consoleCli = new ConsoleCli();
        SlackCli slackCli = new SlackCli();
        WebCli webCli = new WebCli();

        var outStream = new ByteArrayOutputStream();
        var errStream = new ByteArrayOutputStream();
        PrintWriter out = new PrintWriter(outStream);
        PrintWriter err = new PrintWriter(errStream);

        CommandLine.Help.Ansi ansi = CommandLine.Help.Ansi.ON;  // Force ANSI colour support
        CommandLine commandLine = null;
        var channel = exchange.getIn().getHeader(CLI_CHANNEL, String.class);
        if ("console".equalsIgnoreCase(channel)) {
            commandLine = new CommandLine(consoleCli);
            commandLine.setColorScheme(CommandLine.Help.defaultColorScheme(ansi));
            // ANSI style support is limited, so we do variant command classes for slack and web (non-console)
        } else if ("slack".equalsIgnoreCase(channel)) {
            commandLine = new CommandLine(slackCli);
            commandLine.setColorScheme(MrkdwnStyle.defaultHtmlColorScheme(ansi));
        } else {
            commandLine = new CommandLine(webCli);
            commandLine.setColorScheme(HtmlStyle.defaultHtmlColorScheme(ansi));
        }
        commandLine.setOut(out).setErr(err);

        try {
            CommandLine.ParseResult parseResult = commandLine.parseArgs(args);

            if (commandLine.isUsageHelpRequested()) {
                return formatChannelResponse(channel, commandLine.getUsageMessage(), true);
            } else if (commandLine.isVersionHelpRequested()) {
                commandLine.printVersionHelp(out);
                return formatChannelResponse(channel, (new String(outStream.toByteArray())), true);
            }

            // invoke the command logic
            CommandLine.ParseResult sub = parseResult.subcommand();
            if (sub != null) {
                var clazz = sub.commandSpec().userObject().getClass();

                if (sub.isUsageHelpRequested()) {
                    return formatChannelResponse(channel, sub.commandSpec().commandLine().getUsageMessage(), true);
                }
                if (sub.isVersionHelpRequested()) {
                    sub.commandSpec().commandLine().printVersionHelp(out);
                    return formatChannelResponse(channel, new String(outStream.toByteArray()), true);
                }

                // Check for nested subcommands
                CommandLine.ParseResult nestedSub = sub.subcommand();
                if (nestedSub != null) {
                    if (nestedSub.isUsageHelpRequested()) {
                        return formatChannelResponse(channel, nestedSub.commandSpec().commandLine().getUsageMessage(), true);
                    }
                    if (nestedSub.isVersionHelpRequested()) {
                        nestedSub.commandSpec().commandLine().printVersionHelp(out);
                        return formatChannelResponse(channel, new String(outStream.toByteArray()), true);
                    }

                    if (nestedSub.commandSpec().userObject() instanceof CommandLine.HelpCommand) {
                        return helpCliProcessor.execute(commandLine, out, err, args, outStream, (CommandLine.HelpCommand) nestedSub.commandSpec().userObject(), channel);
                    }

                    if (sub.commandSpec().userObject() instanceof Ctl && nestedSub.commandSpec().userObject() instanceof Apply) {
                        return ctlCliProcessor.execute(sub, (Apply) nestedSub.commandSpec().userObject(), content, exchange, channel);
                    }
                    if (sub.commandSpec().userObject() instanceof Ctl && nestedSub.commandSpec().userObject() instanceof Get) {
                        return ctlCliProcessor.execute(sub, (Get) nestedSub.commandSpec().userObject(), content, exchange, channel);
                    }
                }

                if (sub.commandSpec().userObject() instanceof CommandLine.HelpCommand) {
                    return helpCliProcessor.execute(commandLine, out, err, args, outStream, (CommandLine.HelpCommand) sub.commandSpec().userObject(), channel);
                }

                if (sub.commandSpec().userObject() instanceof Encrypt) {
                    return encryptionCliProcessor.execute(sub, (Encrypt) sub.commandSpec().userObject(), content, channel);
                }
                if (sub.commandSpec().userObject() instanceof Decrypt) {
                    return encryptionCliProcessor.execute(sub, (Decrypt) sub.commandSpec().userObject(), content, channel);
                }
                if (sub.commandSpec().userObject() instanceof Digest) {
                    return encryptionCliProcessor.execute(sub, (Digest) sub.commandSpec().userObject(), content, channel);
                }
                if (sub.commandSpec().userObject() instanceof Jwt) {
                    return jwtCliProcessor.execute(sub, (Jwt) sub.commandSpec().userObject(), content, channel);
                }

            } else {
                return formatChannelResponse(channel, commandLine.getUsageMessage(), true);
            }

        } catch (CommandLine.ParameterException ex) {
            commandLine.getErr().println(ex.getMessage());
            if (!CommandLine.UnmatchedArgumentException.printSuggestions(ex, commandLine.getErr())) {
                err.flush();
                return formatChannelResponse(channel, new String(errStream.toByteArray()));
            }
            return formatChannelResponse(channel, new String(errStream.toByteArray()));
        } catch (RemoteException re) {
            return switch (re.getRemoteExceptionName()) {
                case "org.springframework.security.authentication.BadCredentialsException",
                     "org.springframework.security.authentication.LockedException",
                     "org.springframework.security.authentication.DisabledException",
                     "java.lang.IllegalAccessException", "org.chthonios.core.lang.InvalidCredentialException",
                     "org.chthonios.core.lang.UnauthenticatedAccessException",
                     "org.chthonios.core.lang.UnauthorisedAccessException",
                     "org.chthonios.core.lang.ServiceUnavailableException",
                     "io.jsonwebtoken.security.SignatureException", "io.jsonwebtoken.ExpiredJwtException",
                     "io.jsonwebtoken.PrematureJwtException" -> throw re;
                default -> formatChannelResponse(channel, re.getMessage());
            };

        } catch (Exception ex) {
            return formatChannelResponse(channel, ex.getMessage());
        }
        return "Unable to process command.";
    }
}
