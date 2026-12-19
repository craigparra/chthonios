package org.chthonios.core.sdk;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;

import java.util.Map;

/** Re-resolve at send time so a handle obtained during startup sees the complete local catalog. */
public final class MailAdapter {
    private final MailAdapters adapters;
    private final String name;

    MailAdapter(MailAdapters adapters, String name) {
        this.adapters = adapters;
        this.name = name;
    }

    /** Sends mail with a body given as text, taking the addresses from headers. */
    public RemoteExchange<MailResult> send(String body, Map<String, String> headers) throws Exception {
        return adapters.send(name, body, headers);
    }

    /** Sends a mail request. Headers override its fields. */
    public RemoteExchange<MailResult> send(MailRequest body, Map<String, String> headers) throws Exception {
        return adapters.send(name, body, headers);
    }
}
