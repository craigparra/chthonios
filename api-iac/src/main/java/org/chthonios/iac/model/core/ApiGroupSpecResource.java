package org.chthonios.iac.model.core;

import java.util.List;

/**
 * Describes a single resource kind exposed within an {@link ApiGroupSpecVersion}, including the
 * allowed HTTP verbs for that kind.
 *
 * @since 1.0.0
 */
public class ApiGroupSpecResource {

    /** The resource kind name. */
    String kind;
    /** The list of verbs (e.g. {@code get}, {@code list}, {@code create}) permitted for this resource. */
    List<String> verbs;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ApiGroupSpecResource() {
    }

    /**
     * Constructs an {@code ApiGroupSpecResource} with the given kind and verbs.
     *
     * @param kind  the resource kind name
     * @param verbs the list of allowed verbs
     */
    public ApiGroupSpecResource(String kind, List<String> verbs) {
        this.kind = kind;
        this.verbs = verbs;
    }

    /**
     * Returns the resource kind.
     *
     * @return the kind string
     */
    public String getKind() {
        return kind;
    }

    /**
     * Sets the resource kind.
     *
     * @param kind the kind string to set
     */
    public void setKind(String kind) {
        this.kind = kind;
    }

    /**
     * Returns the list of allowed verbs for this resource.
     *
     * @return the verb list
     */
    public List<String> getVerbs() {
        return verbs;
    }

    /**
     * Sets the list of allowed verbs for this resource.
     *
     * @param verbs the verb list to set
     */
    public void setVerbs(List<String> verbs) {
        this.verbs = verbs;
    }
}
