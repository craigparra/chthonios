package org.chthonios.cli;

import org.apache.camel.CamelContext;
import org.apache.camel.support.DefaultExchange;
import org.chthonios.cli.bus.CliProcessor;
import org.chthonios.cli.conf.TestConf;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.sdk.Resources;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.conf.Properties.PROFILE_IN_MEMORY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Resource commands against a stubbed IAC client. */
@ActiveProfiles(PROFILE_IN_MEMORY)
@SpringBootTest(classes = TestConf.class, properties = "spring.ldap.embedded.port=0")
class CtlCommandsTest {

    @Autowired private CliProcessor cli;
    @Autowired private CamelContext camel;
    @Autowired private ObjectMapper json;
    @MockitoBean private Resources resources;

    private Object run(String channel, Object content, String... args) throws Exception {
        var exchange = new DefaultExchange(camel);
        exchange.getIn().setHeader(CLI_CHANNEL, channel);
        return cli.execute(exchange, args, content);
    }

    private String console(String... args) throws Exception {
        return (String) run("console", null, args);
    }

    /** The text of each section that Slack would show. */
    private List<String> slack(String... args) throws Exception {
        var reply = json.readTree((String) run("slack", null, args));
        return reply.get("blocks").valueStream().map(block -> block.get("text").get("text").asString()).toList();
    }

    private static RemoteExchange<Object> reply(Object body) {
        return new RemoteExchange<>(body);
    }

    @Test
    void getTreatsWordsAfterTheKindAsNames() throws Exception {
        when(resources.get(anyMap(), isNull(), eq("lab"), eq("Twin"), any(), any()))
                .thenAnswer(call -> reply("Twin/" + call.getArgument(4)));
        assertEquals("Twin/one", console("ctl", "get", "Twin", "one", "-n", "lab"));
        assertEquals("Twin/one\nTwin/two", console("ctl", "get", "Twin", "one", "two", "-n", "lab"));
        assertEquals("Twin/one\nTwin/two", console("ctl", "get", "Twin/one", "Twin/two", "-n", "lab"));
        verify(resources, times(5)).get(anyMap(), isNull(), eq("lab"), eq("Twin"), any(), any());
        verifyNoMoreInteractions(resources);
    }

    @Test
    void getRefusesMixedOrMalformedTargets() {
        for (String[] args : new String[][]{{"Twin/one", "two"}, {"Twin", "a/b"}, {"a/b/c"}, {"/one"}, {"Twin/"}, {"Twin,"}}) {
            var command = new String[args.length + 2];
            command[0] = "ctl";
            command[1] = "get";
            System.arraycopy(args, 0, command, 2, args.length);
            assertThrows(BadRequestException.class, () -> console(command), String.join(" ", args));
        }
        verifyNoInteractions(resources);
    }

    @Test
    void applyReadsYamlTextWhenToldTo() throws Exception {
        when(resources.insertOrUpdate(anyMap(), any(), anyBoolean())).thenReturn(new RemoteExchange<>());
        run("console", "kind: Twin\n---\nkind: Pair\n", "ctl", "apply", "-f", "-", "-i", "application/yaml");
        var sent = ArgumentCaptor.forClass(org.chthonios.iac.model.core.CreateResourcesRequest.class);
        verify(resources).insertOrUpdate(anyMap(), sent.capture(), eq(false));
        assertEquals(List.of(Map.of("kind", "Twin"), Map.of("kind", "Pair")), sent.getValue().getResources());
    }

    @Test
    void longSlackRepliesAreSplitIntoSectionsSlackAccepts() throws Exception {
        var line = "Twin/" + "x".repeat(60) + " <a> & b";
        when(resources.list(anyMap(), isNull(), isNull(), eq("Twin"), any(), isNull(), isNull()))
                .thenReturn(reply(String.join("\n", java.util.Collections.nCopies(200, line))));
        var sections = slack("ctl", "get", "Twin");
        assertTrue(sections.size() > 1 && sections.size() <= 50);
        for (var section : sections) {
            assertTrue(section.length() <= 3000);
            assertTrue(section.startsWith("```") && section.endsWith("```"));
        }
        assertTrue(sections.getFirst().contains("&lt;a&gt; &amp; b"));
        assertFalse(sections.getFirst().contains("<a>"));
    }

    @Test
    void aVeryLongSlackReplySaysWhatIsMissing() throws Exception {
        when(resources.list(anyMap(), isNull(), isNull(), eq("Twin"), any(), isNull(), isNull()))
                .thenReturn(reply(String.join("\n", java.util.Collections.nCopies(5000, "y".repeat(80)))));
        var sections = slack("ctl", "get", "Twin");
        assertEquals(50, sections.size());
        assertTrue(sections.getLast().contains("--limit"));
    }

    private static Map<String, Object> resource(String kind, String name, String revision) {
        return Map.of("kind", kind, "metadata", Map.of("name", name, "annotations", Map.of(
                "iac.chthonios.org/revision", revision, "iac.chthonios.org/state", "active",
                "iac.chthonios.org/modified-by", "ann", "iac.chthonios.org/modified-at", "0",
                "iac.chthonios.org/created-at", String.valueOf(System.currentTimeMillis() - 7_200_000))));
    }

    private static RemoteExchange<Object> list(boolean more, Object... items) {
        return reply(Map.of("metadata", Map.of("continue", more, "count", items.length),
                "spec", Map.of("items", List.of(items))));
    }

    private void refused(String... args) {
        assertThrows(BadRequestException.class, () -> console(args), String.join(" ", args));
    }

    @Test
    void getPassesPagingSortingAndApiVersion() throws Exception {
        when(resources.list(anyMap(), eq("lab/v1"), eq("lab"), eq("Twin"), any(), eq("20"), eq("10"))).thenReturn(reply("page"));
        assertEquals("page", console("ctl", "get", "Twin", "-n", "lab", "--api-version", "lab/v1",
                "--limit", "10", "--offset", "20", "--sort", "created_at:desc", "--sort", "name"));
        var selectors = ArgumentCaptor.forClass(org.chthonios.iac.model.core.ResourceSelectors.class);
        verify(resources).list(anyMap(), any(), any(), any(), selectors.capture(), any(), any());
        assertEquals(List.of("created_at desc", "name asc"), selectors.getValue().getSorts());
        refused("ctl", "get", "Twin", "--limit", "0");
        refused("ctl", "get", "Twin", "--offset", "-1");
        refused("ctl", "get", "Twin", "--sort", "name:sideways");
    }

    @Test
    void getAcrossNamespacesPassesPagingAndApiVersion() throws Exception {
        when(resources.listKindred(anyMap(), eq("lab/v1"), eq("Twin"), any(), isNull(), eq("5"))).thenReturn(reply("kind"));
        when(resources.listKindredResourcesWithName(anyMap(), eq("lab/v1"), eq("Twin"), eq("one"), any(), isNull(), eq("5")))
                .thenReturn(reply("named"));
        assertEquals("kind", console("ctl", "get", "Twin", "-A", "--api-version", "lab/v1", "--limit", "5"));
        assertEquals("named", console("ctl", "get", "Twin/one", "-A", "--api-version", "lab/v1", "--limit", "5"));
    }

    @Test
    void getAllListsANamespaceWithEachKind() throws Exception {
        when(resources.listNamespace(anyMap(), eq("lab"), any(), isNull(), isNull()))
                .thenReturn(list(true, resource("Twin", "one", "1"), resource("Pair", "two", "1")));
        var text = console("ctl", "get", "all", "-n", "lab");
        assertTrue(text.contains("Twin/one") && text.contains("Pair/two") && text.contains("active"), text);
        assertTrue(text.contains("--offset"), text);
        // IAC ignores selectors on this request, so the command must not pretend to apply them.
        refused("ctl", "get", "all", "-n", "lab", "-l", "a=b");
        refused("ctl", "get", "all", "-n", "lab", "--sort", "name");
        refused("ctl", "get", "all");
        refused("ctl", "get", "all", "-A");
        refused("ctl", "get", "all", "one", "-n", "lab");
    }

    @Test
    void historyShowsRevisions() throws Exception {
        when(resources.listResourceLogs(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), any(), isNull(), isNull(),
                isNull(), isNull(), isNull(), eq("2"))).thenReturn(list(false, resource("Twin", "one", "8"), resource("Twin", "one", "7")));
        for (String command : new String[]{"history", "revisions"}) {
            var text = console("ctl", command, "Twin/one", "-n", "lab", "--limit", "2");
            assertTrue(text.startsWith("REVISION"), text);
            assertTrue(text.contains("1970-01-01T00:00:00Z") && text.contains("ann"), text);
            assertTrue(text.indexOf("\n8 ") < text.indexOf("\n7 "), text);
        }
        refused("ctl", "history", "Twin");
        // IAC records revisions only where a policy says so, which an empty table would not explain.
        when(resources.listResourceLogs(anyMap(), any(), any(), any(), eq("two"), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(list(false));
        assertTrue(console("ctl", "history", "Twin/two").contains("ResourceLogPolicyBinding"));
    }

    @Test
    void childrenAndParentFollowTheHierarchy() throws Exception {
        when(resources.listResourceChildren(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("Pair"), eq("one"), any(),
                isNull(), isNull())).thenReturn(reply("children"));
        when(resources.getResourceParent(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), any())).thenReturn(reply("parent"));
        assertEquals("children", console("ctl", "children", "Twin/one", "Pair", "-n", "lab"));
        assertEquals("parent", console("ctl", "parent", "Twin/one", "-n", "lab"));
        assertTrue(slack("ctl", "parent", "Twin/one", "-n", "lab").getFirst().contains("parent"));
        assertTrue(((String) run("web", null, "ctl", "parent", "Twin/one", "-n", "lab")).contains("parent"));
    }

    @Test
    void deletingNamedResourcesNeedsNoConfirmation() throws Exception {
        when(resources.delete(anyMap(), isNull(), eq("lab"), eq("Twin"), any(), any())).thenReturn(reply(Map.of()));
        assertEquals("Deleted Twin/one\nDeleted Twin/two", console("ctl", "delete", "Twin", "one", "two", "-n", "lab"));
        assertTrue(slack("ctl", "delete", "Twin/one", "-n", "lab").getFirst().contains("Deleted Twin/one"));
        refused("ctl", "delete", "Twin/one", "-l", "a=b");
    }

    @Test
    void deletingAKindOnlyPreviewsUntilConfirmed() throws Exception {
        when(resources.list(anyMap(), isNull(), eq("lab"), eq("Twin"), any(), isNull(), isNull()))
                .thenReturn(list(false, resource("Twin", "one", "1")));
        var preview = slack("ctl", "delete", "Twin", "-n", "lab", "-l", "a=b").getFirst();
        assertTrue(preview.contains("Twin/one") && preview.contains("--yes") && preview.contains("children"), preview);
        verify(resources, never()).delete(anyMap(), any(), any(), any(), any(), any(), any());

        var deleted = new org.chthonios.iac.model.core.ResultList();
        deleted.setMetadata(new org.chthonios.iac.model.core.ResultListMetadata(1, 0, 5));
        deleted.getMetadata().setContinue(true);
        deleted.setSpec(json.convertValue(Map.of("items", List.of(resource("Twin", "one", "1"))),
                org.chthonios.iac.model.core.ResultListSpec.class));
        when(resources.delete(anyMap(), isNull(), eq("lab"), eq("Twin"), any(), isNull(), isNull()))
                .thenReturn(new RemoteExchange<>(deleted));
        var text = console("ctl", "delete", "Twin", "-n", "lab", "-l", "a=b", "--yes");
        assertTrue(text.contains("Deleted 1 Twin") && text.contains("Twin/one") && text.contains("again"), text);
        var selectors = ArgumentCaptor.forClass(org.chthonios.iac.model.core.ResourceSelectors.class);
        verify(resources).delete(anyMap(), any(), any(), any(), selectors.capture(), any(), any());
        assertEquals(List.of("a=b"), selectors.getValue().getLabelSelectors());
        refused("ctl", "delete", "Twin", "-n", "lab", "-l", "", "--yes");
    }

    @Test
    void deletingANamespaceOnlyPreviewsUntilConfirmed() throws Exception {
        when(resources.listNamespace(anyMap(), eq("lab"), any(), isNull(), isNull()))
                .thenReturn(list(false, resource("Twin", "one", "1")));
        var preview = console("ctl", "delete", "all", "-n", "lab");
        assertTrue(preview.contains("Twin/one") && preview.contains("namespace lab") && preview.contains("--yes"), preview);
        // IAC ignores selectors here, so accepting one would delete more than was asked for.
        refused("ctl", "delete", "all", "-n", "lab", "-l", "a=b", "--yes");
        refused("ctl", "delete", "all", "--yes");
        verify(resources, never()).deleteNamespace(anyMap(), any(), any(), any(), any());

        when(resources.deleteNamespace(anyMap(), eq("lab"), any(), isNull(), isNull())).thenReturn(list(false));
        assertTrue(console("ctl", "delete", "all", "-n", "lab", "--yes").contains("Deleted namespace lab"));

        // IAC deletes one page and then the namespace itself, which would strand the rest.
        when(resources.listNamespace(anyMap(), eq("big"), any(), isNull(), isNull()))
                .thenReturn(list(true, resource("Twin", "one", "1")));
        refused("ctl", "delete", "all", "-n", "big", "--yes");
        verify(resources, never()).deleteNamespace(anyMap(), eq("big"), any(), any(), any());
    }

    @Test
    void labelAndAnnotateSendEveryPairAtOnce() throws Exception {
        when(resources.label(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(reply(Map.of()));
        when(resources.annotate(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(reply(Map.of()));
        assertEquals("Labelled Twin/one", console("ctl", "label", "Twin/one", "a=b", "url=x=y", "-n", "lab"));
        var sent = ArgumentCaptor.forClass(org.chthonios.iac.model.core.CreateResourcesRequest.class);
        verify(resources).label(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), isNull(), sent.capture(), eq(false));
        assertEquals(Map.of("a", "b", "url", "x=y"), sent.getValue().getResources());
        assertTrue(console("ctl", "annotate", "Twin/one", "a=b", "-n", "lab", "--dry-run").contains("dry run"));
        verify(resources).annotate(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), isNull(), any(), eq(true));
        refused("ctl", "label", "Twin/one");
        refused("ctl", "label", "Twin/one", "a");
        refused("ctl", "label", "Twin/one", "=b");
        refused("ctl", "label", "Twin/one", "a=b", "a=c");
    }

    @Test
    void moveKeepsTheNamespaceUnlessGivenAnother() throws Exception {
        when(resources.move(anyMap(), any(), any(), any(), any(), any(), any())).thenReturn(reply(Map.of()));
        assertEquals("Moved Twin/one to two", console("ctl", "move", "Twin/one", "two", "-n", "lab"));
        verify(resources).move(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), eq("lab"), eq("two"));
        assertEquals("Moved Twin/one to other/two", console("ctl", "move", "Twin/one", "other/two", "-n", "lab"));
        verify(resources).move(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), eq("other"), eq("two"));
        refused("ctl", "move", "Twin/one", "a/b/c");
        refused("ctl", "move", "Twin/one", "/b");
    }

    @Test
    void runSendsInputAndShowsTheResult() throws Exception {
        when(resources.execute(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(reply(Map.of("fired", "<3>")));
        assertTrue(slack("ctl", "run", "RuleSet/r", "fire", "-n", "lab", "--data", "{\"a\":1}").getFirst()
                .contains("&lt;3&gt;"));
        verify(resources).execute(anyMap(), isNull(), eq("lab"), eq("RuleSet"), eq("r"), eq("fire"), eq(Map.of("a", 1)), eq(false));
        run("console", "b: 2", "ctl", "execute", "RuleSet/r", "fire", "-f", "-", "-i", "yaml", "--dry-run");
        // YAML is a list of documents, as in the IAC API.
        verify(resources).execute(anyMap(), isNull(), isNull(), eq("RuleSet"), eq("r"), eq("fire"), eq(List.of(Map.of("b", 2))), eq(true));
        refused("ctl", "run", "RuleSet/r", "fire", "--data", "{");
    }

    @Test
    void runPublishesATypedEvent() throws Exception {
        when(resources.execute(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(reply(null));
        assertEquals("Ran publish on CloudEventDestination/d", console("ctl", "run", "CloudEventDestination/d", "publish",
                "--type", "lab.ready", "--data", "{}"));
        verify(resources).execute(argThat(headers -> "lab.ready".equals(headers.get("ce-type"))), eq("iac.chthonios.org/v1"),
                isNull(), eq("CloudEventDestination"), eq("d"), eq("publish"), eq(Map.of()), eq(false));
    }

    @Test
    void runCannotReachTheBuiltInVerbs() {
        // The bus would treat these as the real operations, ignoring --yes and --dry-run.
        for (String verb : new String[]{"delete", "DELETE", "delete-collection", "delete-namespace", "move", "label",
                "annotate", "insert-or-update", "transform", "get", "list", "observe", "enumerate"}) {
            refused("ctl", "run", "Twin/one", verb, "--dry-run");
        }
        verifyNoInteractions(resources);
    }

    @Test
    void applyCanBeTriedFirst() throws Exception {
        when(resources.insertOrUpdate(anyMap(), any(), anyBoolean())).thenReturn(new RemoteExchange<>());
        run("console", "kind: Twin", "ctl", "apply", "-f", "-", "-i", "yaml", "--dry-run");
        verify(resources).insertOrUpdate(anyMap(), any(), eq(true));
    }

    @Test
    void theTerminalCanAskForTheWholeResource() throws Exception {
        var body = Map.of("kind", "Twin");
        when(resources.label(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean())).thenReturn(reply(body));
        when(resources.getResourceParent(anyMap(), any(), any(), any(), any(), any())).thenReturn(reply(body));
        assertEquals(body, run("console", null, "ctl", "label", "Twin/one", "a=b", "-o", "json"));
        assertEquals(body, run("console", null, "ctl", "parent", "Twin/one", "-o", "yaml"));
    }

    @Test
    void eachClientOffersOnlyWhatSuitsIt() throws Exception {
        for (String command : new String[]{"get", "history", "children", "parent", "delete", "label", "annotate", "move", "run"}) {
            assertTrue(slack("ctl", command, "--help").getFirst().contains("Usage"), command);
            assertTrue(console("ctl", command, "--help").contains("--output"), command);
        }
        for (String command : new String[]{"delete", "label", "annotate", "move", "run", "apply"}) {
            assertTrue(((String) run("web", null, "ctl", command)).contains("Unmatched argument"), command);
        }
        assertTrue(slack("ctl", "apply").getFirst().contains("Unmatched argument"));
        assertFalse(slack("ctl", "run", "--help").getFirst().contains("--file"));
        verifyNoInteractions(resources);
    }

    @Test
    void historyTakesRevisionAndTimeRanges() throws Exception {
        when(resources.listResourceLogs(anyMap(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(list(false, resource("Twin", "one", "3")));
        long now = System.currentTimeMillis();
        console("ctl", "history", "Twin/one", "--from-revision", "2", "--to-revision", "5",
                "--since", "2h", "--until", "2099-01-01T00:00:00Z");
        var since = ArgumentCaptor.forClass(String.class);
        verify(resources).listResourceLogs(anyMap(), isNull(), isNull(), eq("Twin"), eq("one"), any(), eq("2"), eq("5"),
                since.capture(), eq("4070908800000"), isNull(), isNull());
        assertTrue(Math.abs(now - 7_200_000 - Long.parseLong(since.getValue())) < 60_000, since.getValue());
        refused("ctl", "history", "Twin/one", "--since", "yesterday");
    }

    @Test
    void applyCanCreateResourcesUnderAParent() throws Exception {
        when(resources.insertOrUpdate(anyMap(), any(), any(), any(), any(), any(), any(), anyBoolean()))
                .thenReturn(new RemoteExchange<>());
        run("console", Map.of("kind", "Twin"), "ctl", "apply", "-f", "a.json", "--parent", "Pair/two",
                "--parent-namespace", "lab", "--dry-run");
        verify(resources).insertOrUpdate(anyMap(), isNull(), eq("lab"), eq("Pair"), eq("two"), eq("parent"), any(), eq(true));
        assertThrows(BadRequestException.class, () -> run("console", Map.of("kind", "Twin"),
                "ctl", "apply", "-f", "a.json", "--parent-namespace", "lab"));
        verifyNoMoreInteractions(resources);
    }

    @Test
    void transformSavesTheResultOfOneExpression() throws Exception {
        when(resources.transform(anyMap(), any(), any(), any(), any(), anyBoolean(), any())).thenReturn(reply(Map.of()));
        assertEquals("Transformed Twin/one (dry run, nothing changed)",
                console("ctl", "transform", "Twin/one", "groovy(body)", "-n", "lab", "--dry-run"));
        var selectors = ArgumentCaptor.forClass(org.chthonios.iac.model.core.ResourceSelectors.class);
        verify(resources).transform(anyMap(), isNull(), eq("lab"), eq("Twin"), eq("one"), eq(true), selectors.capture());
        assertEquals(List.of("groovy(body)"), selectors.getValue().getOutputTransformers());
        refused("ctl", "transform", "Twin/one", " ");
        refused("ctl", "transform", "Twin/one", "groovy(body)", "groovy(body)");
        assertTrue(((String) run("web", null, "ctl", "transform", "Twin/one", "groovy(body)")).contains("transform"));
        verifyNoMoreInteractions(resources);
    }
}
