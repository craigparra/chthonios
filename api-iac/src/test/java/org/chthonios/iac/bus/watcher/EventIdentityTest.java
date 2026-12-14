package org.chthonios.iac.bus.watcher;

import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.core.auth.GroupLookup;
import org.chthonios.core.auth.TokenChecker;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.sdk.ResourceEvent;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iam.realm.user.PasswordHashes;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.List;
import java.util.Set;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("in-memory")
class EventIdentityTest extends AbstractIacServiceTest {
    @Autowired private CamelContext camel;
    @Autowired private AutowireCapableBeanFactory factory;
    @Autowired @Qualifier("resourceService") private ResourceService service;
    @Autowired private GroupLookup groups;
    @Autowired private TokenChecker tokens;

    @Autowired
    EventIdentityTest(ObjectMapper mapper, YAMLFactory yaml) {
        super(mapper, yaml);
    }

    @AfterEach
    void clear() {
        ThreadLocalState.clear();
    }

    @Test
    void eventReplaysKeepTheOriginalEvidenceEvenWhenItHasExpired() throws Exception {
        var details = new AuthenticationDetails("default", "ben", List.of(iacAudience), List.of("iac:read"),
                null, List.of(), 1, "version-a", 2L);
        var context = new ResourceEventContext();
        context.setResource(resource());
        context.setSubject("ben");
        context.setAuthenticationDetails(details);
        var publisher = new CapturingPublisher();
        publisher.setObjectMapper(objectMapper);
        publisher.publishEvent(context, "create");
        String json = publisher.exchange.getHeader(IAM_AUTH_DETAILS);
        assertEquals("version-a", objectMapper.readTree(json).path("evidence_id").stringValue());
        service.withContext(deliver(json));
        assertEquals(details, currentCaller());
        assertThrows(org.chthonios.core.lang.ServiceUnavailableException.class, () -> groups.groups(currentCaller()));
    }

    @Test
    void anEventHandlerKeepsThePatsGroupLimit() throws Exception {
        var details = new AuthenticationDetails("default", "ben", List.of(iacAudience), List.of("iac:write"),
                List.of("DG-Editors"), List.of(), Long.MAX_VALUE);
        var context = new ResourceEventContext();
        context.setResource(resource());
        context.setVerb("create");
        context.setSubject("ben");
        context.setAuthenticationDetails(details);
        var publisher = new CapturingPublisher();
        publisher.setObjectMapper(objectMapper);
        // A queued publication need not run on the caller's thread.
        ThreadLocalState.clear();
        publisher.publishEvent(context, "create");
        var event = deliver(publisher.exchange.getHeader(IAM_AUTH_DETAILS));
        assertEquals(details, event.getAuthenticationDetails());
        assertEquals("ben", event.getSubject());
        service.withContext(event);
        assertEquals(Set.of("DG-Editors"), groups.groups(currentCaller()));
    }

    @Test
    void anEventHandlerWorksAfterTheTokenHasExpired() throws Exception {
        var details = new AuthenticationDetails("default", "ben", List.of(iacAudience), List.of("iac:read"),
                null, List.of(), 1);
        var event = deliver(objectMapper.writeValueAsString(details));
        service.withContext(event);
        assertEquals(details, currentCaller());
        assertTrue(groups.groups(currentCaller()).contains("DG-Developers"));
        service.withContext(new ResourceEventContext());
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_AUTH_DETAILS));
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_AUTH_SUBJECT));
    }

    @Test
    void anEventOfThePreviousReleaseIsHandled() throws Exception {
        var event = deliver("""
                {"subject":"ben","audience":["iac"],"roles":["DG-Editors"],"expires":1}
                """);
        assertEquals("default", event.getAuthenticationDetails().realm());
        assertTrue(event.getAuthenticationDetails().has("iac:write"));
        assertTrue(event.getAuthenticationDetails().roles().isEmpty());
        service.withContext(event);
        assertEquals(Set.of("DG-Editors"), groups.groups(currentCaller()));
    }

    @Test
    void noGroupListLeavesIac(@Autowired @Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate db) throws Exception {
        db.update("""
                insert into realm_users (realm, username_key, username, password_hash)
                values ('default', 'event-user', 'event-user', ?)
                """, PasswordHashes.hash("event-password"));
        db.update("""
                insert into realm_group_members (realm, group_name, username_key)
                select 'default', 'event-team-' || lpad(x, 4, '0'), 'event-user' from system_range(1, 5000)
                """);
        var details = tokens.check(token("event-user", "event-password", iacAudience));
        var memberships = groups.groups(details);
        assertTrue(memberships.contains("event-team-5000"));
        // Even an old caller supplying resolved roles cannot add them to a new event.
        var event = new ResourceEventContext();
        event.setAuthenticationDetails(new AuthenticationDetails(details.realm(), details.subject(), details.audience(),
                details.scopes(), null, List.copyOf(memberships), details.expires()));
        event.setSubject(details.name());
        service.withContext(event);
        var publisher = new CapturingPublisher();
        publisher.setObjectMapper(objectMapper);
        publisher.publishEvent(resource(), "create");
        assertFalse(objectMapper.writeValueAsString(publisher.exchange).contains("event-team-"));
        assertEquals(details, objectMapper.readValue(publisher.exchange.getHeader(IAM_AUTH_DETAILS), AuthenticationDetails.class));
        assertFalse(publisher.exchange.getHeaders().containsKey("x-chth-iam-auth-roles"));
    }

    @Test
    void aPassphraseNeverAppearsInEventJsonOrLogs() {
        var event = new ResourceEventContext();
        event.setPassphrase("private-value");
        assertFalse(event.toString().contains("private-value"));
        assertFalse(objectMapper.writeValueAsString(event).contains("private-value"));
    }

    @Test
    void aFailingWatcherRestoresItsCallersIdentity() throws Exception {
        var watcher = new Probe();
        factory.autowireBean(watcher);
        watcher.fail = true;
        ThreadLocalState.headers.get().put(IAM_AUTH_SUBJECT, "outer");
        var message = message("{\"subject\":\"ben\",\"roles\":[]}");
        message.getIn().setHeader(IAM_PASSPHRASE, "event-value");
        assertThrows(IllegalStateException.class, () -> watcher.eventProcessor().process(message));
        assertEquals("ben", watcher.captured.getSubject());
        assertEquals("outer", ThreadLocalState.headers.get().get(IAM_AUTH_SUBJECT));
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_PASSPHRASE));
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_AUTH_DETAILS));
    }

    private ResourceEventContext deliver(String json) throws Exception {
        var watcher = new Probe();
        factory.autowireBean(watcher);
        watcher.eventProcessor().process(message(json));
        assertFalse(ThreadLocalState.headers.get().containsKey(IAM_AUTH_DETAILS));
        return watcher.captured;
    }

    private Exchange message(String json) {
        Exchange exchange = new DefaultExchange(camel);
        exchange.getIn().setBody(objectMapper.writeValueAsString(resource()));
        exchange.getIn().setHeader(IAC_EVENT_TIMESTAMP, "1");
        exchange.getIn().setHeader(IAC_EVENT_VERB, "create");
        exchange.getIn().setHeader(IAM_AUTH_SUBJECT, "ben");
        exchange.getIn().setHeader(IAM_AUTH_DETAILS, json);
        return exchange;
    }

    private static class Probe extends AbstractResourceEventWatcher {
        private ResourceEventContext captured;
        private boolean fail;

        @Override public String getApiVersion() { return "iac.chthonios.org/v1"; }
        @Override public String getKind() { return "Resource"; }
        @Override public String getWatcherId() { return "event-probe"; }

        @Override
        public void process(Exchange exchange) throws Exception {
            captured = getResourceEventContext(exchange);
            assertEquals(objectMapper.writeValueAsString(captured.getAuthenticationDetails()),
                    ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS));
            if (fail) throw new IllegalStateException("handler failed");
        }
    }

    private AuthenticationDetails currentCaller() {
        return objectMapper.readValue(ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS), AuthenticationDetails.class);
    }

    private Resource resource() {
        return new Resource("iac.chthonios.org/v1", "Resource", new ResourceMetadata("example", "default"));
    }

    private static class CapturingPublisher extends ResourceEvent {
        RemoteExchange<?> exchange;

        @Override
        public <In> void asyncSend(RemoteExchange<In> event) {
            exchange = event;
        }
    }
}
