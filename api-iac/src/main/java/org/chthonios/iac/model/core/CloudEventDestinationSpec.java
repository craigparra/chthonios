package org.chthonios.iac.model.core;

/** The deployment owns the connection and its credentials. */
public class CloudEventDestinationSpec {
    private String connectionRef;

    /** Creates an empty specification for deserialisation. */
    public CloudEventDestinationSpec() {}

    /** Creates a specification that names a deployment connection. */
    public CloudEventDestinationSpec(String connectionRef) { this.connectionRef = connectionRef; }

    public String getConnectionRef() { return connectionRef; }
    public void setConnectionRef(String connectionRef) { this.connectionRef = connectionRef; }
}
