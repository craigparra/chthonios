package org.chthonios.message.provider.slack;

import org.chthonios.core.model.HttpEncoding;
import org.chthonios.core.model.HttpFailure;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.message.spi.*;
import org.chthonios.message.transport.im.InstantMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SlackProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private final HttpAdapter adapter = mock(HttpAdapter.class);
    private final SlackProvider provider = new SlackProvider(adapter);
    private final InstantMessage message = new InstantMessage(List.of("C1"), "private");
    private final ProviderContext context = new ProviderContext(Map.of(), "request-1");

    @EnableAutoConfiguration
    static class Plugins {}

    @Test void standalonePluginsRejectInvalidChannelsAndText() {
        new ApplicationContextRunner().withUserConfiguration(Plugins.class)
                .withInitializer(app -> app.getBeanFactory().registerSingleton("httpAdapters",
                        new HttpAdapters(new HttpAddresses(new MockEnvironment()))))
                .run(app -> {
                    var transport = app.getBean(MessageTransport.class);
                    assertEquals("slack", app.getBean(MessageProviderFactory.class).type());
                    for (String to : List.of("null", "[]", "\"C1\"", "[\"C1\",null]", "[1]", "[\" \"]")) {
                        var input = new MessageContext(Map.of("to", JSON.readTree(to),
                                "content", JSON.valueToTree("text")), "id");
                        assertThrows(IllegalArgumentException.class, () -> transport.resolve(input));
                    }
                    for (String text : List.of("null", "\" \"", "42")) {
                        var input = new MessageContext(Map.of("to", JSON.readTree("[\"C1\"]"),
                                "content", JSON.readTree(text)), "id");
                        assertThrows(IllegalArgumentException.class, () -> transport.resolve(input));
                    }
                });
    }

    @Test void requiresOnlyALogicalAdapterName() {
        var factory = new SlackFactory(new HttpAdapters(new HttpAddresses(new MockEnvironment())));
        for (var settings : List.of(Map.<String, String>of(), Map.of("adapter", "http://example.org"),
                Map.of("adapter", "remote", "token", "private"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> factory.create(new ProviderConfiguration("engineering", settings)));
        }
        assertNotNull(factory.create(new ProviderConfiguration("engineering", Map.of("adapter", "remote"))));
    }

    @Test void rejectsInvalidOverridesBeforeDispatch() {
        for (String blocks : List.of("{}", "null", "[\"not a block\"]")) {
            var invalid = new ProviderContext(Map.of("blocks", JSON.readTree(blocks)), "id");
            assertThrows(IllegalArgumentException.class, () -> provider.prepare(message, invalid));
        }
        for (String thread : List.of("1", "null", "\" \"")) {
            var invalid = new ProviderContext(Map.of("threadTs", JSON.readTree(thread)), "id");
            assertThrows(IllegalArgumentException.class, () -> provider.prepare(message, invalid));
        }
        verifyNoInteractions(adapter);
    }

    @Test void freezesUnicodeTextAndBlocksWithExplicitCorrelation() throws Exception {
        var channels = new ArrayList<>(List.of("C1"));
        var text = "🚀 \"ready\"\n雪\\";
        var input = new InstantMessage(channels, text);
        channels.clear();
        var blocks = JSON.createArrayNode();
        blocks.addObject().put("type", "section").putObject("text").put("type", "plain_text").put("text", text);
        var delivery = provider.prepare(input, new ProviderContext(Map.of("blocks", blocks), "request-1")).getFirst();
        blocks.removeAll();
        verifyNoInteractions(adapter);
        when(adapter.request(any(), eq("request-1"))).thenReturn(reply(200, "{\"ok\":true}"));
        assertEquals("accepted", delivery.execute().status());
        var request = ArgumentCaptor.forClass(HttpRequestContext.class);
        verify(adapter).request(request.capture(), eq("request-1"));
        assertEquals(HttpEncoding.JSON, request.getValue().encoding());
        var body = request.getValue().body();
        assertEquals("C1", body.get("channel").stringValue());
        assertEquals(text, body.get("text").stringValue());
        assertEquals(text, body.at("/blocks/0/text/text").stringValue());
        assertNull(delivery.target());
        assertFalse(input.toString().contains("ready"));
    }

    @Test void requiresBothHttpSuccessAndBooleanAcceptanceAndNeverRetries() throws Exception {
        when(adapter.request(any(), eq("request-1")))
                .thenReturn(reply(403, "{\"ok\":true}"))
                .thenReturn(reply(503, "{\"ok\":true}"))
                .thenReturn(reply(200, "{\"ok\":\"true\"}"))
                .thenReturn(reply(200, "{\"ok\":true,\"ts\":\"private-token\"}"))
                .thenReturn(failure("CONNECT"))
                .thenReturn(failure("TIMEOUT"))
                .thenThrow(new IOException("private-token"));
        var failed = new DeliveryOutcome("failed", null, "rejected");
        var unknown = new DeliveryOutcome("unknown", null, "unconfirmed");
        for (var expected : List.of(failed, unknown, unknown, new DeliveryOutcome("accepted", null, null),
                failed, unknown, unknown)) {
            assertEquals(expected, provider.prepare(message, context).getFirst().execute());
        }
        verify(adapter, times(7)).request(any(), eq("request-1"));
        verifyNoMoreInteractions(adapter);
    }

    private RemoteExchange<HttpResponseContext> reply(int status, String json) {
        return new RemoteExchange<>(new HttpResponseContext(status, Map.of(), "application/json",
                HttpEncoding.JSON, JSON.readTree(json), null));
    }

    private RemoteExchange<HttpResponseContext> failure(String code) {
        return new RemoteExchange<>(new HttpResponseContext(null, Map.of(), null, null, null,
                new HttpFailure(code, "private-token")));
    }
}
