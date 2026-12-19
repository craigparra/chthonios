package org.chthonios.cli.command;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * The {@code cache} command, with one operation for each in the cache client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Command(name = "cache",
        description = "Distributed memory cache with map and list semantics, and one-time secrets.",
        sortOptions = false,
        mixinStandardHelpOptions = true,
        usageHelpWidth = 256,
        usageHelpAutoWidth = false)
public class Cache extends NamespaceCommand {

    /** The cache operations that a caller can name. */
    public enum Operation {
        put, get, remove, evict, clear, map, add, push, pop, enqueue, dequeue, first, last, size, list, stash, unstash
    }

    @Parameters(index = "0", paramLabel = "OPERATION", description = "one of: ${COMPLETION-CANDIDATES}")
    public Operation operation;

    @Parameters(index = "1", arity = "0..1", paramLabel = "VALUE", description = "the value for put, add, push, enqueue or stash")
    public String value;

    @Option(names = {"-i", "--index"}, description = "the position in the list, from 0, for add, get or remove", paramLabel = "index")
    public Integer index;

    @Option(names = "--ttl", description = "how long to keep the value, in seconds. 0 keeps a put value for ever", paramLabel = "seconds")
    public Long ttl;

    @Option(names = "--idle", description = "how long to keep an unused value, in seconds. 0 for ever", paramLabel = "seconds")
    public Long idle;
}
