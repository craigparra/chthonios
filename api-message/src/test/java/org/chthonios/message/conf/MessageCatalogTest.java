package org.chthonios.message.conf;

import org.chthonios.message.spi.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MessageCatalogTest {

    private static final String ROOT = "chthonios.service.message.";
    private static final String MAIL = ROOT + "transports.mail.";
    private static final String PRIMARY = MAIL + "providers.primary.";
    private static final MessageSettings EMPTY = new MessageSettings(List.of(), Map.of(), Map.of(), 100, 8);
    private static final Transport TRANSPORT = new Transport("mail");
    private static final Factory<CharSequence> SMTP = new Factory<>("mail", CharSequence.class);

    private record Transport(String name) implements MessageTransport<String> {
        public Class<String> attributes() { return String.class; }
        public List<Field> fields() {
            return List.of(new Field("to", null, List.class), new Field("labels", null, Map.class),
                    new Field("matrix", null, String[][].class));
        }
        public String resolve(MessageContext input) { return input.fields().get("to").get(0).asString(); }
    }

    private record Factory<T>(String transport, Class<T> attributes) implements MessageProviderFactory<T> {
        public String type() { return "smtp"; }
        public List<Field> fields() { return List.of(new Field("tag", "message-tag", String.class)); }
        public MessageProvider<T> create(ProviderConfiguration config) {
            String adapter = config.settings().get("adapter");
            if (adapter == null) throw new IllegalArgumentException("Missing adapter");
            return (message, context) -> List.of(new Delivery() {
                public DeliveryTarget target() { return new DeliveryTarget(config.name()); }
                public DeliveryOutcome execute() { return new DeliveryOutcome("accepted", adapter, null); }
            });
        }
    }

    private ApplicationContextRunner gateway() {
        return new ApplicationContextRunner().withUserConfiguration(MessageCatalog.class)
                .withBean(Transport.class, () -> TRANSPORT)
                .withBean(Factory.class, () -> SMTP);
    }

    @Test
    void composeSelectedInstances() {
        gateway().withPropertyValues(
                ROOT + "default-transports=mail", ROOT + "defaults.to[0]=common",
                MAIL + "default-providers=primary", MAIL + "defaults.to[0]=mailbox",
                MAIL + "providers.secondary.type=smtp", MAIL + "providers.secondary.adapter=internal",
                PRIMARY + "type=smtp", PRIMARY + "adapter=corporate", PRIMARY + "defaults.tag=urgent"
        ).run(context -> {
            MessageCatalog catalog = context.getBean(MessageCatalog.class);
            assertEquals(List.of("mail"), catalog.transports());
            assertEquals(List.of("mail"), catalog.defaults());
            assertEquals(List.of("primary", "secondary"), catalog.instances("mail"));
            assertEquals(List.of("primary"), catalog.defaults("mail"));
            assertEquals(JsonMapper.shared().createArrayNode().add("common"), catalog.fieldDefaults().get("to"));
            assertEquals("mailbox", catalog.fieldDefaults("mail").get("to").get(0).asString());
            assertEquals("urgent", catalog.fieldDefaults("mail", "primary").get("tag").asString());
            assertTrue(catalog.fieldDefaults("mail", "secondary").isEmpty());
            var primary = catalog.branch("mail", "primary");
            assertEquals(List.of(new Field("tag", "message-tag", String.class)), primary.extensions());
            assertEquals("primary", prepare(primary, catalog).target().label());
            assertEquals("corporate", prepare(primary, catalog).execute().reference());
            assertEquals("internal", prepare(catalog.branch("mail", "secondary"), catalog).execute().reference());
            assertThrows(IllegalArgumentException.class, () -> catalog.branch("mail", "smtp"));
        });
    }

    private static <T> Delivery prepare(MessageCatalog.Binding<T> binding, MessageCatalog catalog) {
        T message = binding.transport().resolve(new MessageContext(catalog.fieldDefaults(), "id"));
        return binding.provider().prepare(message, new ProviderContext(Map.of(), "id")).getFirst();
    }

    @Test
    void onlyExplicitConfigurationActivatesAnInstance() {
        gateway().run(context -> {
            MessageCatalog empty = context.getBean(MessageCatalog.class);
            assertTrue(empty.transports().isEmpty());
            assertTrue(empty.defaults().isEmpty());
        });
        gateway().withPropertyValues(MAIL + "providers.smtp.adapter=internal").run(context -> {
            MessageCatalog catalog = context.getBean(MessageCatalog.class);
            assertEquals(List.of("smtp"), catalog.instances("mail"));
            assertTrue(catalog.defaults("mail").isEmpty());
        });
    }

    @Test
    void checksInstalledFactoriesEvenWhenNotEnabled() {
        assertThrows(IllegalArgumentException.class, this::wrongTransportClass);
        assertThrows(IllegalArgumentException.class, () -> new MessageCatalog(EMPTY, List.of(), List.of(SMTP)));
        assertThrows(IllegalArgumentException.class, () ->
                new MessageCatalog(EMPTY, List.of(TRANSPORT, TRANSPORT), List.of()));
        assertThrows(IllegalArgumentException.class, () ->
                new MessageCatalog(EMPTY, List.of(TRANSPORT), List.of(SMTP, SMTP)));
        new MessageCatalog(EMPTY, List.of(TRANSPORT, new Transport("im")),
                List.of(SMTP, new Factory<>("im", String.class)));
    }

    private void wrongTransportClass() {
        new MessageCatalog(EMPTY, List.of(TRANSPORT), List.of(new Factory<>("mail", Integer.class)));
    }

    @Test
    void rejectsBrokenDefaultsAndInvalidInstancesAtStartup() {
        var configured = gateway().withPropertyValues(PRIMARY + "adapter=corporate", PRIMARY + "type=smtp");
        for (String invalid : List.of(ROOT + "default-transports=sms", MAIL + "default-providers=unknown",
                MAIL + "default-providers=primary,primary", PRIMARY + "type=unknown",
                PRIMARY + "defaults.unknown=unused", ROOT + "max-units=0", ROOT + "concurrency=-1")) {
            configured.withPropertyValues(invalid).run(context ->
                    assertNotNull(context.getStartupFailure(), invalid));
        }
        gateway().withPropertyValues(PRIMARY + "type=smtp").run(context -> assertNotNull(context.getStartupFailure()));
    }

    @Test
    void snapshotsPluginInputsAndRedactsDiagnostics() {
        var recipients = JsonMapper.shared().createArrayNode().add("sensitive");
        var message = new MessageContext(Map.of("to", recipients), "id");
        var provider = new ProviderContext(Map.of("to", recipients), "id");
        recipients.add("changed");
        message.fields().get("to").asArray().add("changed");
        provider.fields().get("to").asArray().add("changed");
        assertEquals(1, message.fields().get("to").size());
        assertEquals(1, provider.fields().get("to").size());
        var settings = new HashMap<>(Map.of("token", "sensitive"));
        var configuration = new ProviderConfiguration("primary", settings);
        settings.clear();
        assertEquals("sensitive", configuration.settings().get("token"));
        for (Object value : List.of(message, provider, configuration, new DeliveryTarget("sensitive"),
                new DeliveryOutcome("failed", "sensitive", "sensitive"))) {
            assertFalse(value.toString().contains("sensitive"));
        }
    }

    @Test
    void requiresExplicitAttributeTypesEvenForDormantPlugins() {
        assertThrows(IllegalArgumentException.class, () ->
                new MessageCatalog(EMPTY, List.of(TRANSPORT), List.of(new Factory<>("mail", null))));
    }

    @Test
    void preservesOrderedSelectorsAndNestedDefaultsAcrossReads() {
        gateway().withPropertyValues(MAIL + "default-providers=smtp,primary",
                MAIL + "providers.smtp.adapter=internal", PRIMARY + "type=smtp", PRIMARY + "adapter=corporate",
                PRIMARY + "defaults.to[1]=second", PRIMARY + "defaults.to[0]=first").run(context -> {
            MessageCatalog catalog = context.getBean(MessageCatalog.class);
            assertEquals(List.of("smtp", "primary"), catalog.defaults("mail"));
            catalog.fieldDefaults("mail", "primary").get("to").asArray().add("changed");
            assertEquals(JsonMapper.shared().createArrayNode().add("first").add("second"),
                    catalog.fieldDefaults("mail", "primary").get("to"));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "42"})
    void bindsIndexedListsWithoutConvertingNumericObjectKeys(String key) {
        gateway().withPropertyValues(PRIMARY + "type=smtp", PRIMARY + "adapter=corporate",
                ROOT + "defaults.to[0]=recipient", ROOT + "defaults.labels[" + key + "]=common",
                MAIL + "defaults.labels[" + key + "]=transport", PRIMARY + "defaults.labels[" + key + "]=provider"
        ).run(context -> {
            MessageCatalog catalog = context.getBean(MessageCatalog.class);
            var json = JsonMapper.shared();
            assertEquals(json.createArrayNode().add("recipient"), catalog.fieldDefaults().get("to"));
            assertEquals(json.createObjectNode().put(key, "common"), catalog.fieldDefaults().get("labels"));
            assertEquals(json.createObjectNode().put(key, "transport"), catalog.fieldDefaults("mail").get("labels"));
            assertEquals(json.createObjectNode().put(key, "provider"),
                    catalog.fieldDefaults("mail", "primary").get("labels"));
        });
    }

    @Test
    void reconstructsNestedIndexedDefaultsForDeclaredArrayDimensions() {
        gateway().withPropertyValues(PRIMARY + "type=smtp", PRIMARY + "adapter=corporate",
                ROOT + "defaults.matrix[0][1]=two", ROOT + "defaults.matrix[0][0]=one",
                ROOT + "defaults.matrix[1][0]=three").run(context -> {
            var catalog = context.getBean(MessageCatalog.class);
            assertEquals(JsonMapper.shared().valueToTree(List.of(List.of("one", "two"), List.of("three"))),
                    catalog.fieldDefaults().get("matrix"));
        });
    }

    @Test
    void emptyDeploymentNeedsNoPlugins() {
        new ApplicationContextRunner().withUserConfiguration(MessageCatalog.class)
                .withPropertyValues(ROOT + "queue.uri=direct:message")
                .run(context -> assertTrue(context.getBean(MessageCatalog.class).transports().isEmpty()));
    }
}
