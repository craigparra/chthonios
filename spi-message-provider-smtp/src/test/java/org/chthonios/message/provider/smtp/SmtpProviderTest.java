package org.chthonios.message.provider.smtp;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.mail.MailRequest;
import org.chthonios.core.model.mail.MailResult;
import org.chthonios.core.sdk.MailAdapters;
import org.chthonios.core.sdk.MailAddresses;
import org.chthonios.message.spi.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.MAIL_STATUS;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SmtpProviderTest {
    private final MailAdapters sdkDuringPreparation = mock(MailAdapters.class);
    private final SmtpFactory factory = new SmtpFactory(sdkDuringPreparation, new MailAddresses(new MockEnvironment()));
    private final MailRequest request = new MailRequest(List.of("to@example.org"), List.of("cc@example.org"),
            List.of("secret@example.org"), null, "reply@example.org", "Notice", "Private", true, "private-id");
    private final Map<String, String> headers = Map.of(CORRELATION_ID, "request-1");

    @EnableAutoConfiguration
    static class Plugins {}

    // No gateway scan or local bus-mail dependency. These providers can use a remote named adapter.
    @Test void importsStandalonePluginsAndRejectsEncodedControls() {
        new ApplicationContextRunner().withUserConfiguration(Plugins.class)
                .withBean(MailAdapters.class, () -> sdkDuringPreparation)
                .withBean(MailAddresses.class, () -> new MailAddresses(new MockEnvironment()))
                .run(context -> {
                    var smtp = context.getBean(MessageProviderFactory.class);
                    assertNotNull(smtp.create(new ProviderConfiguration("primary", Map.of("adapter", "remote"))));
                    var mail = context.getBean(MessageTransport.class);
                    var json = JsonMapper.shared();
                    var message = new MessageContext(Map.of("content", json.valueToTree("test"), "bcc",
                            json.valueToTree(List.of("=?UTF-8?Q?Name=0D=0AX-Test=3A_value?= <bad@example.org>"))), "id");
                    assertThrows(IllegalArgumentException.class, () -> mail.resolve(message));
                    verifyNoInteractions(sdkDuringPreparation);
                });
    }

    private Delivery prepare() {
        var provider = factory.create(new ProviderConfiguration("primary", Map.of("adapter", "corporate")));
        var units = provider.prepare(request, new ProviderContext(Map.of(), "request-1"));
        assertEquals(1, units.size());
        return units.getFirst();
    }

    @Test void singleEnvelopeForEachSelectedInstance() throws Exception {
        var delivery = prepare();
        verifyNoInteractions(sdkDuringPreparation);
        var response = new RemoteExchange<>(new MailResult("accepted", "ref123", null));
        response.setHeader(MAIL_STATUS, "200");
        when(sdkDuringPreparation.send("corporate", request, headers)).thenReturn(response);
        assertEquals(new DeliveryOutcome("accepted", "ref123", null), delivery.execute());
        verify(sdkDuringPreparation).send("corporate", request, headers);
        verifyNoMoreInteractions(sdkDuringPreparation);
    }

    @Test void rejectsMissingUnknownOrUnsafeSettingsBeforeDispatch() {
        for (var settings : List.of(Map.<String, String>of(), Map.of("adapter", "http://example.org"),
                Map.of("adapter", "corporate", "host", "example.org"))) {
            assertThrows(IllegalArgumentException.class, () -> factory.create(new ProviderConfiguration("primary", settings)));
        }
        verifyNoInteractions(sdkDuringPreparation);
    }

    @Test void neverPublishesPrivateAdapterDiagnosticsOrRetriesLostReplies() throws Exception {
        var rejected = new RemoteExchange<>(new MailResult("failed", null, "secret@example.org"));
        rejected.setHeader(MAIL_STATUS, "400");
        var unsafe = new RemoteExchange<>(new MailResult("accepted", "secret@example.org", null));
        unsafe.setHeader(MAIL_STATUS, "200");
        when(sdkDuringPreparation.send("corporate", request, headers))
                .thenReturn(rejected).thenReturn(unsafe).thenThrow(new IOException("secret@example.org"));
        var failure = prepare().execute();
        assertEquals("failed", failure.status());
        assertFalse(String.valueOf(failure.error()).contains("secret"));
        assertEquals(new DeliveryOutcome("accepted", null, null), prepare().execute());
        var lost = prepare().execute();
        assertEquals("unknown", lost.status());
        assertFalse(String.valueOf(lost.error()).contains("secret"));
        verify(sdkDuringPreparation, times(3)).send("corporate", request, headers);
    }
}
