package org.chthonios.cli.command;

/** A command whose text layout the terminal can swap for JSON or YAML. */
public interface Formatted {

    /** The format the caller asked for, or null for text. */
    default String format() {
        return null;
    }
}
