package org.chthonios.message.provider.telstra;

import org.chthonios.core.model.HttpEncoding;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.HttpAdapters;
import org.chthonios.core.sdk.HttpAddresses;
import org.chthonios.message.spi.*;
import org.chthonios.message.transport.sms.SmsMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TelstraProviderTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String ID = "a4c56015-91ad-4903-83c9-862b1c191afa";
    private final HttpAdapter adapter = mock(HttpAdapter.class);
    private final TelstraProvider provider = new TelstraProvider(adapter, 500);
    private final SmsMessage group = new SmsMessage(List.of("0491570006", "+61491570007"), "Alerts", "Ready");
    private final ProviderContext context = new ProviderContext(Map.of("tags", JSON.readTree("[\"release\"]")), "ref");

    @EnableAutoConfiguration
    static class Plugins {}

    @Test void standaloneSmsValidatesNumbersAndContentIndependentlyOfTelstra() {
        new ApplicationContextRunner().withUserConfiguration(Plugins.class)
                .withInitializer(app -> app.getBeanFactory().registerSingleton("httpAdapters",
                        new HttpAdapters(new HttpAddresses(new MockEnvironment()))))
                .run(app -> {
                    assertEquals("telstra", app.getBean(MessageProviderFactory.class).type());
                    var transport = app.getBean(MessageTransport.class);
                    for (String to : List.of("null", "[]", "[\" \"]", "[1]", "[\"123\",null]",
                            "[\"channel\"]", "[\"+0000\"]", "[\"+1234567890123456\"]")) {
                        var input = new MessageContext(Map.of("to", JSON.readTree(to),
                                "content", JSON.valueToTree("Ready")), "id");
                        assertThrows(IllegalArgumentException.class, () -> transport.resolve(input));
                    }
                    var national = JSON.readTree("[\"07700900123\"]");
                    for (String content : List.of("null", "\" \"", "42")) {
                        var input = new MessageContext(Map.of("to", national, "content", JSON.readTree(content)), "id");
                        assertThrows(IllegalArgumentException.class, () -> transport.resolve(input));
                    }
                    var input = new MessageContext(Map.of("to", national, "content", JSON.valueToTree("Ready")), "id");
                    assertEquals(new SmsMessage(List.of("07700900123"), null, "Ready"), transport.resolve(input));
                });
    }

    @Test void accountLimitsAndLogicalNamesAreCheckedBeforeUse() {
        var factory = new TelstraFactory(new HttpAdapters(new HttpAddresses(new MockEnvironment())));
        for (var settings : List.of(Map.<String, String>of(), Map.of("adapter", "https://example.org"),
                Map.of("adapter", "mobile", "token", "private"), Map.of("adapter", "mobile", "max-recipients", "0"),
                Map.of("adapter", "mobile", "max-recipients", "501"))) {
            assertThrows(IllegalArgumentException.class,
                    () -> factory.create(new ProviderConfiguration("au", settings)));
        }
        var trial = factory.create(new ProviderConfiguration("au", Map.of("adapter", "mobile", "max-recipients", "5")));
        assertEquals(1, trial.prepare(numbers(5), context).size());
        assertThrows(IllegalArgumentException.class, () -> trial.prepare(numbers(6), context));
        var paid = factory.create(new ProviderConfiguration("au", Map.of("adapter", "mobile")));
        assertEquals(1, paid.prepare(numbers(500), context).size());
        assertThrows(IllegalArgumentException.class, () -> paid.prepare(numbers(501), context));
    }

    private SmsMessage numbers(int count) {
        return new SmsMessage(IntStream.range(0, count).mapToObj(i -> "04" + (91000000 + i)).toList(),
                "0491570006", "Ready");
    }

    @Test void rejectsInvalidSendersNationalDestinationsAndTagsDuringPreparation() {
        for (var invalid : List.of(new SmsMessage(group.to(), null, "Ready"),
                new SmsMessage(group.to(), "TwelveChars1", "Ready"),
                new SmsMessage(group.to(), "a.b", "Ready"),
                new SmsMessage(List.of("0312345678"), "Alerts", "Ready"))) {
            assertThrows(IllegalArgumentException.class, () -> provider.prepare(invalid, context));
        }
        for (String tags : List.of("{}", "[1]", "[\" \"]", "[null]",
                "[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\",\"h\",\"i\",\"j\",\"k\"]")) {
            var invalid = new ProviderContext(Map.of("tags", JSON.readTree(tags)), "ref");
            assertThrows(IllegalArgumentException.class, () -> provider.prepare(group, invalid));
        }
        verifyNoInteractions(adapter);
    }

    @Test void sendsOneScalarRecipientAndExposesOnlyAConfirmedUuid() throws Exception {
        var message = new SmsMessage(List.of("0491570006"), "Alerts", "Ready");
        var delivery = provider.prepare(message, new ProviderContext(Map.of(), "ref")).getFirst();
        assertNull(delivery.target());
        verifyNoInteractions(adapter);
        when(adapter.request(any(), eq("ref"))).thenReturn(reply(201, JSON.readTree("""
                {"status":"sent","to":"0491570006","messageId":"a4c56015-91ad-4903-83c9-862b1c191afa"}
                """)));
        assertEquals(new DeliveryOutcome("accepted", ID, null), delivery.execute());
        var request = ArgumentCaptor.forClass(HttpRequestContext.class);
        verify(adapter).request(request.capture(), eq("ref"));
        var outbound = request.getValue();
        assertEquals(HttpEncoding.JSON, outbound.encoding());
        assertEquals(JSON.readTree("""
                {"to":"0491570006","from":"Alerts","messageContent":"Ready"}
                """), outbound.body());
        assertFalse(message.toString().contains("Ready"));
    }

    @Test void reportsGroupAcceptanceRefusalAndLossWithoutReplay() throws Exception {
        var accepted = fixture("accepted");
        when(adapter.request(any(), eq("ref")))
                .thenReturn(reply(201, accepted))
                .thenReturn(reply(400, fixture("rejected")))
                .thenReturn(reply(503, accepted))
                .thenThrow(new IOException("private"));
        var unknown = new DeliveryOutcome("unknown", null, "unconfirmed");
        assertEquals(new DeliveryOutcome("accepted", null, null), sendGroup());
        assertEquals(new DeliveryOutcome("failed", null, "rejected"), sendGroup());
        assertEquals(unknown, sendGroup());
        assertEquals(unknown, sendGroup());
        verify(adapter, times(4)).request(any(), eq("ref"));
        verifyNoMoreInteractions(adapter);
    }

    @Test void incompleteOrContradictoryGroupEvidenceIsUnknown() throws Exception {
        var accepted = (ObjectNode) fixture("accepted");
        var ambiguous = List.of(
                fixture("partial"),
                accepted.deepCopy().put("messageId", ID),
                accepted.deepCopy().set("messageId", JSON.valueToTree(List.of(ID, ID))),
                accepted.deepCopy().set("messageId", JSON.valueToTree(List.of(ID, "private"))),
                accepted.deepCopy().putNull("status"),
                accepted.deepCopy().put("status", "partial"),
                accepted.deepCopy().set("errors", fixture("rejected").get("errors")),
                accepted.deepCopy().put("to", "0491570006"),
                accepted.deepCopy().set("to", JSON.valueToTree(group.to().reversed())));
        for (var body : ambiguous) {
            when(adapter.request(any(), eq("ref"))).thenReturn(reply(201, body));
            assertEquals(new DeliveryOutcome("unknown", null, "unconfirmed"), sendGroup());
        }
        verify(adapter, times(ambiguous.size())).request(any(), eq("ref"));
    }

    private DeliveryOutcome sendGroup() throws Exception {
        return provider.prepare(group, context).getFirst().execute();
    }

    private JsonNode fixture(String name) throws IOException {
        try (var input = getClass().getResourceAsStream("/telstra/" + name + ".json")) {
            return JSON.readTree(input);
        }
    }

    private RemoteExchange<HttpResponseContext> reply(int status, JsonNode body) {
        return new RemoteExchange<>(new HttpResponseContext(status, Map.of(), "application/json",
                HttpEncoding.JSON, body, null));
    }
}
