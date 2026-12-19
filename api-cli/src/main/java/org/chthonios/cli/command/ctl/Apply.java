package org.chthonios.cli.command.ctl;

import picocli.CommandLine;

@CommandLine.Command(name = "apply",
        description = "Apply a resource (upsert)",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)

/**
 * Base picocli command for the {@code ctl apply} sub-command.
 *
 * <p>Upserts (creates or updates) a resource from a file or stdin payload,
 * with options for passphrase, output format, and input content-type.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Apply {

    public enum OutputFormat {
        json ("application/json"),
        yaml ("application/yaml"),
        text ("text/plain");
        private final String value;
        OutputFormat (String type) {
            this.value = type;
        }
        public String getValue () {
            return value;
        }
    }

    @CommandLine.Option(names = {"-p","--passphrase"}, paramLabel = "passphrase", description = "passphrase", required = false, defaultValue = "default")
    public String passphrase;

    @CommandLine.Option(names = {"-f", "--file"}, description = "apply the content of the file, use - for stdin", paramLabel = "file", required = false)
    public String filepath;

    @CommandLine.Option(names = {"-o", "--output"}, description = "specifies the content-type of the output", paramLabel = "output format", required = false)
    public String outputFormat;

    @CommandLine.Option(names = {"-i", "--input"}, description = "specifies the content-type of the input, json or yaml", paramLabel = "content-type", required = false)
    public String contentType;

    @CommandLine.Option(names = {"--dry-run"}, description = "check the request without changing anything")
    public boolean dryRun;

    @CommandLine.Option(names = "--parent", description = "make the resources children of this one", paramLabel = "KIND/NAME")
    public String parent;

    @CommandLine.Option(names = "--parent-namespace", description = "the parent's namespace", paramLabel = "namespace")
    public String parentNamespace;
}
