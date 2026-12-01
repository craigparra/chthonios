package org.chthonios.iac.model.core;

public class Notification extends Resource {

    public NotificationSpec spec;

    public Notification() {
    }

    public Notification(ResourceMetadata metadata, NotificationSpec spec) {
        super("iac.chthonios.org/v1", "Notification", metadata);
        this.spec = spec;
    }

    @Override
    public NotificationSpec getSpec() {
        return spec;
    }

    public void setSpec(NotificationSpec spec) {
        this.spec = spec;
    }
}
