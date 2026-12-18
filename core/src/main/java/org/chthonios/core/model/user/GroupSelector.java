package org.chthonios.core.model.user;

/** A group named in a resolve request: expanded into its members, or kept whole as its own channels. */
public record GroupSelector(String name, boolean expand) {}
