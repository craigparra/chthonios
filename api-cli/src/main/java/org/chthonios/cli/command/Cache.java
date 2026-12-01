package org.chthonios.cli.command;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;

@Command (name = "cache",
        version = {"Chthonios Cache 1.9.0"},
        description = "Distributed memory cache with map and list semantics.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false,
        scope = ScopeType.INHERIT)

/**
 * Base picocli command for the {@code cache} command.
 *
 * <p>Provides options and parameters shared by all channel variants of the cache command,
 * including namespace, passphrase, TTL, idle timeout, operation, and key/index selectors.
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class Cache {

    public enum Operation { put, get, add, remove, push, pop, enqueue, dequeue, first, last, size, map, list }

    @Option(names = {"-n","--namespace"}, description = "namespace to reserve for the cache", required = false)
    public String namespace;

    @Option(names = {"-p","--passhrase"}, description = "passphrase for the reserved namespace", required = false)
    public String passhrase;

    @Option(names = {"--ttl"}, description = "the time-to-live (ttl) for the cached value (in seconds); 0 for never", required = false)
    public long ttl;

    @Option(names = {"--idle"}, description = "the idle timeout for the cached value (in seconds); 0 for never", required = false)
    public long idle;

    @CommandLine.Parameters(index = "0", arity = "1", paramLabel = "operation", description = "cache operation, valid vales: ${COMPLETION-CANDIDATES}")
    public Operation operation;

    @CommandLine.ArgGroup(exclusive = true, multiplicity = "0..1")
    public Exclusive exclusiveKey;
    public static class Exclusive {

        @Option(names = {"-k","--key"}, description = "key for map stored value", required = false)
        public String key;

        @Option(names = {"-i","--index"}, description = "index for list stored value", required = false)
        public int index;
    }
}
