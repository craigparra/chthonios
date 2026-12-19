package org.chthonios.cli.bus;

import tools.jackson.core.type.TypeReference;
import org.chthonios.cli.command.*;
import org.chthonios.cli.command.console.ConsoleCli;
import org.chthonios.cli.command.ctl.Annotate;
import org.chthonios.cli.command.ctl.Apply;
import org.chthonios.cli.command.ctl.Children;
import org.chthonios.cli.command.ctl.Delete;
import org.chthonios.cli.command.ctl.Get;
import org.chthonios.cli.command.ctl.History;
import org.chthonios.cli.command.ctl.Label;
import org.chthonios.cli.command.ctl.Move;
import org.chthonios.cli.command.ctl.Parent;
import org.chthonios.cli.command.ctl.Run;
import org.chthonios.cli.command.ctl.Transform;
import org.chthonios.cli.command.slack.SlackCli;
import org.chthonios.cli.command.web.WebCli;
import org.chthonios.cli.model.CliRequest;
import org.chthonios.cli.style.HtmlStyle;
import org.chthonios.cli.style.MrkdwnStyle;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.sdk.BuildVersion;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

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

    /** Runs one parsed command and returns the reply for its channel. */
    @FunctionalInterface
    private interface Handler<T> {
        /** Runs one parsed command and returns the reply to render for the caller's channel. */
        Object execute(CommandLine.ParseResult parsed, T command, Object content, Exchange exchange, String channel)
                throws Exception;
    }

    private final HelpCliProcessor helpCliProcessor;
    private final BuildVersion version;
    private final Map<Class<?>, Handler<?>> handlers = new LinkedHashMap<>();

    CliProcessor(HelpCliProcessor help, EncryptionCliProcessor encryption, CacheCliProcessor cache,
                 DatastoreCliProcessor datastore, JwtCliProcessor jwt, StatusCliProcessor status, CtlCliProcessor ctl,
                 BuildVersion version) {
        this.helpCliProcessor = help;
        this.version = version;
        on(Encrypt.class, encryption::encrypt);
        on(Decrypt.class, encryption::decrypt);
        on(Digest.class, encryption::digest);
        on(Algorithms.class, encryption::algorithms);
        on(Cache.class, cache::execute);
        on(Datastore.class, datastore::execute);
        on(Jwt.class, jwt::execute);
        on(Health.class, status::health);
        on(Versions.class, status::versions);
        on(Apply.class, ctl::apply);
        on(Get.class, ctl::get);
        on(History.class, ctl::history);
        on(Children.class, ctl::children);
        on(Parent.class, ctl::parent);
        on(Delete.class, ctl::delete);
        on(Label.class, ctl::label);
        on(Annotate.class, ctl::annotate);
        on(Move.class, ctl::move);
        on(Run.class, ctl::run);
        on(Transform.class, ctl::transform);
    }

    /** Registers the handler for a shared command class and its channel variants. */
    private <T> void on(Class<T> command, Handler<T> handler) {
        handlers.put(command, handler);
    }

    @SuppressWarnings("unchecked")
    private Handler<Object> handler(Object command) {
        return (Handler<Object>) handlers.entrySet().stream().filter(entry -> entry.getKey().isInstance(command))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    /** Every command reports the running build, named as the caller types it. */
    private void stampVersion(CommandLine commandLine) {
        String name = commandLine.getCommandName();
        boolean root = "ctl".equals(name) || "control".equals(name);
        commandLine.getCommandSpec().version((root ? "ctl " : "ctl " + name + " ") + version);
        commandLine.getSubcommands().values().forEach(this::stampVersion);
    }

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
        var outStream = new ByteArrayOutputStream();
        PrintWriter out = new PrintWriter(outStream, true);

        CommandLine.Help.Ansi ansi = CommandLine.Help.Ansi.ON;  // Force ANSI colour support
        CommandLine commandLine;
        var channel = exchange.getIn().getHeader(CLI_CHANNEL, String.class);
        boolean console = "console".equalsIgnoreCase(channel);
        if (console) {
            commandLine = new CommandLine(new ConsoleCli());
            commandLine.setColorScheme(CommandLine.Help.defaultColorScheme(ansi));
            // ANSI style support is limited, so we do variant command classes for slack and web (non-console)
        } else if ("slack".equalsIgnoreCase(channel)) {
            commandLine = new CommandLine(new SlackCli());
            commandLine.setColorScheme(MrkdwnStyle.defaultHtmlColorScheme(ansi));
        } else {
            commandLine = new CommandLine(new WebCli());
            commandLine.setColorScheme(HtmlStyle.defaultHtmlColorScheme(ansi));
        }
        stampVersion(commandLine);
        commandLine.setOut(out).setErr(out);

        try {
            // The command that was asked for is the innermost one on the line.
            CommandLine.ParseResult parsed = commandLine.parseArgs(args);
            boolean help = parsed.isUsageHelpRequested();
            boolean versionHelp = parsed.isVersionHelpRequested();
            while (!help && !versionHelp && parsed.hasSubcommand()) {
                parsed = parsed.subcommand();
                help = parsed.isUsageHelpRequested();
                versionHelp = parsed.isVersionHelpRequested();
            }
            CommandLine target = parsed.commandSpec().commandLine();
            Object command = parsed.commandSpec().userObject();
            if (command instanceof CommandLine.HelpCommand helpCommand) {
                return helpCliProcessor.execute(commandLine, out, out, args, outStream, helpCommand, channel);
            }
            if (versionHelp) {
                target.printVersionHelp(out);
                return formatChannelResponse(channel, outStream.toString(), true);
            }
            var handler = handler(command);
            // A command group on its own has nothing to run, so it describes itself.
            if (help || handler == null) return formatChannelResponse(channel, target.getUsageMessage(), true);
            return handler.execute(parsed, command, content, exchange, channel);
        } catch (CommandLine.ParameterException ex) {
            out.println(ex.getMessage());
            CommandLine.UnmatchedArgumentException.printSuggestions(ex, out);
            // A console caller is often a script, so it must see a failed status.
            if (console) throw new BadRequestException(outStream.toString().strip());
            return formatChannelResponse(channel, outStream.toString());
        } catch (RemoteException re) {
            if (console || refused(re)) throw re;
            return formatChannelResponse(channel, message(re));
        } catch (Exception ex) {
            if (console) throw ex;
            return formatChannelResponse(channel, message(ex));
        }
    }

    private static String message(Exception ex) {
        return ex.getMessage() == null ? "The command failed." : ex.getMessage();
    }

    /** Refused credentials and unavailable services keep their HTTP status on every channel. */
    private static boolean refused(RemoteException re) {
        return switch (re.getRemoteExceptionName()) {
            case "org.springframework.security.authentication.BadCredentialsException",
                 "org.springframework.security.authentication.LockedException",
                 "org.springframework.security.authentication.DisabledException",
                 "java.lang.IllegalAccessException", "org.chthonios.core.lang.InvalidCredentialException",
                 "org.chthonios.core.lang.UnauthenticatedAccessException",
                 "org.chthonios.core.lang.UnauthorisedAccessException",
                 "org.chthonios.core.lang.ServiceUnavailableException",
                 "io.jsonwebtoken.security.SignatureException", "io.jsonwebtoken.ExpiredJwtException",
                 "io.jsonwebtoken.PrematureJwtException" -> true;
            default -> false;
        };
    }
}
