package org.chthonios.iac.model.core;

/** The deployment owns the connection and its credentials. */
public class CloudEventDestinationSpec {
    private String connectionRef;

    public CloudEventDestinationSpec() {}

    public CloudEventDestinationSpec(String connectionRef) { this.connectionRef = connectionRef; }

    public String getConnectionRef() { return connectionRef; }
    public void setConnectionRef(String connectionRef) { this.connectionRef = connectionRef; }
}
