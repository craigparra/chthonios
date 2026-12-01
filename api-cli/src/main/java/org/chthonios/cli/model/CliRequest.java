package org.chthonios.cli.model;

import java.util.Arrays;

/**
 * Represents a CLI command request sent over the JMS bus.
 *
 * <p>Carries the parsed argument tokens and an optional body payload
 * (e.g., file content for commands that read from stdin).
 *
 * @author Chthonios
 * @since 1.0.0
 */
public class CliRequest {

    private String[] args;
    private Object content;

    /**
     * Returns the CLI argument tokens.
     *
     * @return the argument array
     */
    public String[] getArgs() {
        return args;
    }

    public void setArgs(String[] args) {
        this.args = args;
    }

    /**
     * Returns the optional request body content.
     *
     * @return the content object, or {@code null} if none
     */
    public Object getContent() {
        return content;
    }

    public void setContent(Object content) {
        this.content = content;
    }

    @Override
    /**
     * Returns a string representation of this CLI request.
     *
     * @return a debug string including args and content
     */
    public String toString() {
        return "CliRequest{" +
                "args=" + Arrays.toString(args) +
                ", content=" + content +
                '}';
    }
}
