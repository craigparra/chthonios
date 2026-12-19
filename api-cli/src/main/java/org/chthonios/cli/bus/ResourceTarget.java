package org.chthonios.cli.bus;

import org.chthonios.core.lang.BadRequestException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A kind of resource, or one named resource, as written on the command line.
 *
 * @param kind the kind or one of its aliases
 * @param name the resource name, or null for every resource of the kind
 * @since 1.0.0
 */
record ResourceTarget(String kind, String name) {

    /**
     * Reads {@code KIND[,KIND]}, {@code KIND[,KIND] NAME...} or {@code KIND/NAME...}.
     *
     * @param arguments the command's resource arguments, with at least one entry
     * @return the targets in the order given
     * @throws BadRequestException if an argument is malformed or the forms are mixed
     */
    static List<ResourceTarget> parse(String... arguments) throws BadRequestException {
        var targets = new ArrayList<ResourceTarget>();
        if (arguments[0].contains("/")) {
            for (String argument : arguments) targets.add(named(argument));
            return targets;
        }
        var names = Arrays.asList(arguments).subList(1, arguments.length);
        for (String kind : arguments[0].split(",", -1)) {
            if (kind.isBlank()) throw invalid(arguments[0]);
            if (names.isEmpty()) targets.add(new ResourceTarget(kind, null));
            for (String name : names) {
                if (name.isBlank() || name.contains("/")) throw invalid(name);
                targets.add(new ResourceTarget(kind, name));
            }
        }
        return targets;
    }

    /**
     * Reads {@code KIND/NAME}.
     *
     * @param argument the argument to read
     * @return the named resource
     * @throws BadRequestException if the argument has any other form
     */
    static ResourceTarget named(String argument) throws BadRequestException {
        var parts = argument.split("/", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank() || parts[0].contains(",")) {
            throw invalid(argument);
        }
        return new ResourceTarget(parts[0], parts[1]);
    }

    @Override
    public String toString() {
        return name == null ? kind : kind + "/" + name;
    }

    private static BadRequestException invalid(String argument) {
        return new BadRequestException("Invalid resource: " + argument + ". Use KIND, KIND NAME or KIND/NAME.");
    }
}
