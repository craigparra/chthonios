package org.chthonios.cli.api;

import org.apache.camel.ProducerTemplate;
import org.chthonios.cli.conf.TestConf;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.RemoteException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.sdk.Iam;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.sdk.Resources;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Exercises the CLI-only server, where IAM and IAC are remote services. */
@SpringBootTest(classes = TestConf.class, properties = {
        "spring.ldap.embedded.port=0",
        "chthonios.service.cli.basic-auth=false",
        "chthonios.service.cli.uri=direct:cli-sign-in",
        "chthonios.service.cli.uri.sdk=direct:cli-sign-in"
})
@ActiveProfiles(PROFILE_IN_MEMORY)
class CliSignInTest {
    @MockitoBean private Iam iam;
    @MockitoBean private Resources resources;
    @Autowired private EncryptionService encryption;
    @Autowired private WebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void loginHelpDescribesDeviceApproval() throws Exception {
        var response = mvc.perform(command("login", "--help")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        var help = response.getContentAsString();
        assertTrue(help.contains("device"));
        assertTrue(help.contains("--context"));
        assertTrue(help.contains("--file-store"));
        assertFalse(help.contains("password"));
    }

    @Test
    void aBearerTokenIsPassedOn() throws Exception {
        when(resources.list(anyMap(), isNull(), isNull(), eq("Namespace"), any(), isNull(), isNull())).thenAnswer(call -> {
            Map<String, String> headers = call.getArgument(0);
            assertTrue("opaque".equals(headers.get(IAM_TOKEN)));
            assertFalse(headers.containsKey(IAM_AUTH_SUBJECT));
            assertFalse(headers.containsKey(IAM_AUTHORIZATION));
            return new RemoteExchange<>("result");
        });
        var response = mvc.perform(command("ctl", "get", "Namespace")
                .header(HttpHeaders.AUTHORIZATION, "Bearer opaque")
                .header(IAM_AUTH_SUBJECT, "forged")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals("result", response.getContentAsString());
        assertFalse(response.containsHeader(IAM_TOKEN));
        verifyNoInteractions(iam);
    }

    @Test
    void basicIsRefusedWhenSwitchedOff() throws Exception {
        for (var request : new MockHttpServletRequestBuilder[]{
                command("digest", "hello"),
                post("/").contentType("text/plain").content("hello"),
                post("/parse").contentType("application/x-www-form-urlencoded").param("args", "help")}) {
            var response = mvc.perform(request.header(HttpHeaders.AUTHORIZATION, "bAsIc YTpi")).andReturn().getResponse();
            assertEquals(401, response.getStatus());
            assertTrue(response.getHeaders(HttpHeaders.WWW_AUTHENTICATE).stream()
                    .noneMatch(value -> value.regionMatches(true, 0, "Basic", 0, 5)));
        }
        verifyNoInteractions(iam, resources);
    }

    @Test
    void commandsThatNeedNoLoginStillWorkWithout() throws Exception {
        assertTrue(context.getBeansOfType(SecurityFilterChain.class).isEmpty());
        var digest = mvc.perform(command("digest", "hello")).andReturn().getResponse();
        var encrypted = mvc.perform(command("encrypt", "hello")).andReturn().getResponse();
        assertEquals(200, digest.getStatus());
        assertEquals(encryption.digest("default", 1, "hello"), digest.getContentAsString());
        assertEquals(200, encrypted.getStatus());
        assertEquals("hello", encryption.decrypt("default", encrypted.getContentAsString()));
        verifyNoInteractions(iam, resources);
    }

    @Test
    void theWebFormKeepsArgumentsOutOfTheLocationHeader() throws Exception {
        var response = mvc.perform(post("/parse").contentType("application/x-www-form-urlencoded")
                .accept("text/html").param("args", "encrypt hello -p example")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertFalse(response.containsHeader(HttpHeaders.LOCATION));
        String html = response.getContentAsString();
        assertTrue(html.contains("action=\"parse\""));
        String encrypted = html.substring(html.indexOf("<pre>") + 5, html.indexOf("</pre>")).strip();
        assertEquals("hello", encryption.decrypt("example", encrypted));
        verifyNoInteractions(iam, resources);
    }

    @Test
    void webFormDisplaysDecryptedMarkupLiterallyEvenWithAChannelHeader() throws Exception {
        var encrypted = encryption.encrypt("example", "<em>one & two</em>");
        for (var channel : new String[]{"web", "console", "slack"}) {
            var response = mvc.perform(form("decrypt " + encrypted + " -p example").header(CLI_CHANNEL, channel))
                    .andReturn().getResponse();
            assertEquals(200, response.getStatus());
            assertTrue(response.getContentAsString().contains("<pre>"));
            assertTrue(response.getContentAsString().contains("&lt;em&gt;one &amp; two&lt;/em&gt;"));
        }
    }

    @Test
    void nonWebChannelsRemainPlainTextUnlessDisplayedAsHtml() throws Exception {
        var encrypted = encryption.encrypt("example", "<em>one & two</em>");
        var plain = mvc.perform(command("decrypt", encrypted, "-p", "example")).andReturn().getResponse();
        assertTrue(plain.getContentType().startsWith("text/plain"));
        assertEquals("<em>one & two</em>", plain.getContentAsString());
        for (var channel : new String[]{"console", "slack"}) {
            var html = mvc.perform(get("/").accept("text/html").header(CLI_CHANNEL, channel)
                    .header(CLI_ARGS + 1, "decrypt").header(CLI_ARGS + 2, encrypted)
                    .header(CLI_ARGS + 3, "-p").header(CLI_ARGS + 4, "example")).andReturn().getResponse();
            assertFalse(html.getContentAsString().contains("<em>"));
            // Slack text is already escaped for Slack, and the page shows that payload literally.
            String literal = "slack".equals(channel) ? "&amp;lt;em&amp;gt;one &amp;amp; two&amp;lt;/em&amp;gt;"
                    : "&lt;em&gt;one &amp; two&lt;/em&gt;";
            assertTrue(html.getContentAsString().contains(literal));
        }
    }

    @Test
    void webFormDisplaysCommandErrorsLiterallyButKeepsHelpStyles() throws Exception {
        var error = mvc.perform(form("<em>unknown</em>")).andReturn().getResponse();
        assertTrue(error.getContentAsString().contains("&lt;em&gt;unknown&lt;/em&gt;"));
        var help = mvc.perform(form("--help")).andReturn().getResponse();
        assertTrue(help.getContentAsString().contains("<strong>ctl</strong>"));
    }

    @Test
    void webFormTreatsResourceTextAndRemoteRefusalsAsData() throws Exception {
        when(resources.list(anyMap(), isNull(), isNull(), eq("Namespace"), any(), isNull(), isNull()))
                .thenReturn(new RemoteExchange<>("<em>item</em>"))
                .thenThrow(new RemoteException(UnauthorisedAccessException.class.getName(), "<em>denied</em>", null, null));
        var response = mvc.perform(form("ctl get Namespace")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("&lt;em&gt;item&lt;/em&gt;"));
        var refusal = mvc.perform(form("ctl get Namespace")).andReturn().getResponse();
        assertEquals(403, refusal.getStatus());
        assertTrue(refusal.getContentAsString().contains("&lt;em&gt;denied&lt;/em&gt;"));
    }

    @Test
    void theWebFormDoesNotExposeTheConsoleOutputOption() throws Exception {
        var response = mvc.perform(form("ctl get Namespace -o json").header(CLI_CHANNEL, "console"))
                .andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentType().startsWith("text/html"));
        assertTrue(response.getContentAsString().contains("<pre>"));
        assertTrue(response.getContentAsString().contains("-o"));
        verifyNoInteractions(resources);
    }

    @Test
    void structuredResourcesStayJsonEvenWhenHtmlIsRequested() throws Exception {
        when(resources.list(anyMap(), isNull(), isNull(), eq("Namespace"), any(), isNull(), isNull()))
                .thenReturn(new RemoteExchange<>(Map.of("name", "<em>item</em>")));
        for (var accept : new String[]{"application/json", "text/html"}) {
            var response = mvc.perform(command("ctl", "get", "Namespace", "-o", "json").accept(accept))
                    .andReturn().getResponse();
            assertEquals(200, response.getStatus());
            assertTrue(response.getContentType().startsWith("application/json"));
            assertEquals("[{\"name\":\"<em>item</em>\"}]", response.getContentAsString());
        }
    }

    private MockHttpServletRequestBuilder form(String args) {
        return post("/parse").contentType("application/x-www-form-urlencoded").accept("text/html").param("args", args);
    }

    @Test
    void iacRefusalsKeepTheirStatus() throws Exception {
        for (var refusal : Map.of(InvalidCredentialException.class, 401, UnauthorisedAccessException.class, 403,
                ServiceUnavailableException.class, 503).entrySet()) {
            doThrow(new RemoteException(refusal.getKey().getName(), "Refused", null, null))
                    .when(resources).list(anyMap(), isNull(), isNull(), eq("Namespace"), any(), isNull(), isNull());
            var response = mvc.perform(command("ctl", "get", "Namespace")
                    .header(IAM_TOKEN, "opaque")).andReturn().getResponse();
            assertEquals(refusal.getValue(), response.getStatus());
            assertFalse(response.containsHeader(IAM_TOKEN));
        }
    }

    @Test
    void theBusReplyDoesNotEchoCredentials(@Autowired ProducerTemplate producer) throws Exception {
        doThrow(new RemoteException(InvalidCredentialException.class.getName(), "Refused", null, null))
                .when(resources).list(anyMap(), isNull(), isNull(), eq("Namespace"), any(), isNull(), isNull());
        var commands = Map.of("{\"args\":[\"help\"]}", false, "{\"args\":[\"ctl\",\"get\",\"Namespace\"]}", true);
        for (var command : commands.entrySet()) {
            var reply = producer.request("direct:cli-sign-in", exchange -> {
                exchange.getMessage().setHeader(IAM_TOKEN, "opaque");
                exchange.getMessage().setHeader(IAM_AUTHORIZATION, "opaque");
                exchange.getMessage().setHeader(CLI_ARGS + 12, "input");
                exchange.getMessage().setHeader(CLI_COMMAND_LINE, "input");
                exchange.getMessage().setHeader(CLI_CHANNEL, "console");
                exchange.getMessage().setBody(command.getKey());
            });
            assertEquals(command.getValue(), reply.getMessage().getHeaders().containsKey(EXCEPTION));
            for (String key : new String[]{IAM_TOKEN, IAM_AUTHORIZATION, CLI_ARGS + 12, CLI_COMMAND_LINE}) {
                assertFalse(reply.getMessage().getHeaders().containsKey(key));
            }
        }
    }

    private MockHttpServletRequestBuilder command(String... args) {
        var request = get("/").accept("text/plain").header(CLI_CHANNEL, "console");
        for (int i = 0; i < args.length; i++) request.header(CLI_ARGS + (i + 1), args[i]);
        return request;
    }
}
