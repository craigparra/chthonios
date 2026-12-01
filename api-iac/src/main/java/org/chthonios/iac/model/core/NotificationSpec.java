package org.chthonios.iac.model.core;

import java.util.List;

public class NotificationSpec {

    public ResourceRef contextSchema;
    public String service;
    public String event;
    public String severity;
    public List<String> users;
    public List<String> groups;
    public List<String> slackChannels;
    public List<String> distributionLists;
    public String content;

    public NotificationSpec() {
    }

    public NotificationSpec(ResourceRef contextSchema, String service, String event, String severity, List<String> users, List<String> groups,
                            List<String> slackChannels, List<String> distributionLists,
                            String content) {
        this.contextSchema = contextSchema;
        this.service = service;
        this.event = event;
        this.severity = severity;
        this.users = users;
        this.groups = groups;
        this.slackChannels = slackChannels;
        this.distributionLists = distributionLists;
        this.content = content;
    }

    public ResourceRef getContextSchema() {
        return contextSchema;
    }

    public void setContextSchema(ResourceRef contextSchema) {
        this.contextSchema = contextSchema;
    }

    public String getService() {
        return service;
    }

    public void setService(String service) {
        this.service = service;
    }

    public String getEvent() {
        return event;
    }

    public void setEvent(String event) {
        this.event = event;
    }

    public String getSeverity() {
        return severity;
    }

    public void setSeverity(String severity) {
        this.severity = severity;
    }

    public List<String> getUsers() {
        return users;
    }

    public void setUsers(List<String> users) {
        this.users = users;
    }

    public List<String> getGroups() {
        return groups;
    }

    public void setGroups(List<String> groups) {
        this.groups = groups;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public List<String> getSlackChannels() {
        return slackChannels;
    }

    public void setSlackChannels(List<String> slackChannels) {
        this.slackChannels = slackChannels;
    }

    public List<String> getDistributionLists() {
        return distributionLists;
    }

    public void setDistributionLists(List<String> distributionLists) {
        this.distributionLists = distributionLists;
    }
}
