package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.cache.sdk.Cache;
import org.chthonios.cli.command.Cache.Operation;
import org.chthonios.core.lang.BadRequestException;
import org.springframework.stereotype.Component;
import picocli.CommandLine;

import java.util.Set;

/**
 * Runs the {@code cache} command through the {@link Cache} client.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class CacheCliProcessor extends AbstractCliProcessor {

    private final Cache cache;

    CacheCliProcessor(Cache cache) {
        this.cache = cache;
    }

    /** Runs one cache operation. Operations that only store or discard say so, and never repeat the value. */
    protected Object execute(CommandLine.ParseResult parsed, org.chthonios.cli.command.Cache command, Object content,
                             Exchange exchange, String channel) throws Exception {
        var operation = command.operation;
        checkOptions(parsed, operation, options(operation));
        String value = value(command, content);
        String key = command.key;
        Integer index = command.index;
        switch (operation) {
            case put, evict, unstash -> {
                if (StringUtils.isBlank(key)) throw new BadRequestException("Give " + operation + " a key with -k.");
            }
            case get, remove -> {
                if (StringUtils.isBlank(key) == (index == null)) {
                    throw new BadRequestException("Give " + operation + " a key with -k or a list position with -i.");
                }
            }
            case add -> {
                if (index == null) throw new BadRequestException("Give add a list position with -i, or use push.");
            }
            case clear -> {
                if (StringUtils.isBlank(command.namespace)) throw new BadRequestException("Give clear a namespace with -n.");
            }
            default -> { }
        }

        String namespace = command.namespace;
        String passphrase = command.passphrase;
        String salt = command.salt;
        String iterations = command.iterations();
        String ttl = command.ttl == null ? null : command.ttl.toString();
        String idle = command.idle == null ? null : command.idle.toString();
        Object result = switch (operation) {
            case put -> {
                cache.put(namespace, passphrase, salt, iterations, key, value, ttl, idle);
                yield "Stored " + key + ".";
            }
            case evict -> {
                // The client returns the value as it is stored, encrypted.
                cache.evict(namespace, passphrase, salt, iterations, key);
                yield "Evicted " + key + ".";
            }
            case clear -> {
                cache.clear(namespace, passphrase, salt, iterations);
                yield "Cleared " + namespace + ".";
            }
            case add -> {
                cache.add(namespace, passphrase, salt, iterations, value, index);
                yield "Added at " + index + ".";
            }
            case push -> {
                cache.push(namespace, passphrase, salt, iterations, value);
                yield "Pushed.";
            }
            case enqueue -> {
                cache.enqueue(namespace, passphrase, salt, iterations, value);
                yield "Enqueued.";
            }
            case get -> index == null ? cache.<Object>get(namespace, passphrase, salt, iterations, key).getBody()
                    : cache.<Object>get(namespace, passphrase, salt, iterations, index.intValue()).getBody();
            case remove -> index == null ? cache.<Object>remove(namespace, passphrase, salt, iterations, key).getBody()
                    : cache.<Object>remove(namespace, passphrase, salt, iterations, index.intValue()).getBody();
            case pop -> cache.<Object>pop(namespace, passphrase, salt, iterations).getBody();
            case dequeue -> cache.<Object>dequeue(namespace, passphrase, salt, iterations).getBody();
            case first -> cache.<Object>first(namespace, passphrase, salt, iterations).getBody();
            case last -> cache.<Object>last(namespace, passphrase, salt, iterations).getBody();
            case size -> cache.size(namespace, passphrase, salt, iterations).getBody();
            case map -> cache.map(namespace, passphrase, salt, iterations).getBody();
            case list -> cache.list(namespace, passphrase, salt, iterations).getBody();
            case stash -> cache.stash(value, StringUtils.defaultString(ttl)).getBody();
            case unstash -> cache.unstash(key).getBody();
        };
        return formatResult(channel, result);
    }

    private String value(org.chthonios.cli.command.Cache command, Object content) throws Exception {
        String value = input(command.value, command.file(), content);
        boolean takesValue = switch (command.operation) {
            case put, add, push, enqueue, stash -> true;
            default -> false;
        };
        if (takesValue && StringUtils.isEmpty(value)) throw new BadRequestException("Give " + command.operation + " a value.");
        if (!takesValue && value != null) {
            throw new BadRequestException(command.operation + " takes no value. Give a key with -k.");
        }
        return value;
    }

    private static Set<String> options(Operation operation) {
        return switch (operation) {
            case put -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--file", "--key", "--ttl", "--idle");
            case get, remove -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--key", "--index");
            case evict -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--key");
            case add -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--file", "--index");
            case push, enqueue -> Set.of("--namespace", "--passphrase", "--salt", "--iterations", "--file");
            case stash -> Set.of("--file", "--ttl");
            case unstash -> Set.of("--key");
            default -> Set.of("--namespace", "--passphrase", "--salt", "--iterations");
        };
    }
}
