package org.chthonios.cli.bus;

import org.apache.camel.Exchange;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.cli.command.ctl.Annotate;
import org.chthonios.cli.command.ctl.Apply;
import org.chthonios.cli.command.ctl.Children;
import org.chthonios.cli.command.ctl.Delete;
import org.chthonios.cli.command.ctl.Get;
import org.chthonios.cli.command.ctl.History;
import org.chthonios.cli.command.ctl.Label;
import org.chthonios.cli.command.ctl.Move;
import org.chthonios.cli.command.ctl.PagedCommand;
import org.chthonios.cli.command.ctl.Parent;
import org.chthonios.cli.command.ctl.ResourceCommand;
import org.chthonios.cli.command.ctl.Run;
import org.chthonios.cli.command.ctl.Transform;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.service.publication.PublishRequest;
import org.springframework.stereotype.Component;
import picocli.CommandLine;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.chthonios.core.bus.Headers.IAM_PASSPHRASE;

/**
 * Runs the {@code ctl} (control / integration-as-code) commands through the IAC {@link Resources} client,
 * which checks the caller's permissions.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@Component
public class CtlCliProcessor extends AbstractCliProcessor {

    /** Every operation name that IAC handles itself rather than passing to the resource's kind. */
    private static final Set<String> BUILT_IN = Set.of(Resources.VERB_INSERT_OR_UPDATE, Resources.VERB_GET,
            Resources.VERB_GET_PARENT_RESOURCE, Resources.VERB_ANNOTATE, Resources.VERB_LABEL, Resources.VERB_TRANSFORM,
            Resources.VERB_MOVE, Resources.VERB_LIST, Resources.VERB_LIST_SUBRESOURCES, Resources.VERB_LIST_NAMESPACE,
            Resources.VERB_LIST_KIND, Resources.VERB_LIST_KIND_WITH_NAME, Resources.VERB_LIST_RESOURCE_LOGS,
            Resources.VERB_DELETE, Resources.VERB_DELETE_COLLECTION, Resources.VERB_DELETE_NAMESPACE,
            "observe", "enumerate");

    private final Resources resources;
    private final YAMLFactory yamlFactory;

    CtlCliProcessor(Resources resources, YAMLFactory yamlFactory) {
        this.resources = resources;
        this.yamlFactory = yamlFactory;
    }

    /** Creates or updates the resources in the request content. */
    protected Object apply(CommandLine.ParseResult parsed, Apply apply, Object content, Exchange exchange, String channel)
            throws Exception {
        var request = new CreateResourcesRequest(structured(content, apply.contentType));
        var headers = headers(exchange, apply.passphrase);
        if (apply.parent == null) {
            if (apply.parentNamespace != null) throw new BadRequestException("Use --parent-namespace with --parent.");
            return resources.insertOrUpdate(headers, request, apply.dryRun).getBody();
        }
        var parent = ResourceTarget.named(apply.parent);
        return resources.insertOrUpdate(headers, null, apply.parentNamespace, parent.kind(), parent.name(), "parent",
                request, apply.dryRun).getBody();
    }

    /** Displays resources by kind, by kind and name, or everything in a namespace. */
    protected Object get(CommandLine.ParseResult parsed, Get get, Object content, Exchange exchange, String channel)
            throws Exception {
        boolean table = isText(get.format());
        if (all(get.resources)) {
            if (get.allNamespaces) throw new BadRequestException("Use all with one namespace, not --all-namespaces.");
            var body = everything(get, get.selectors, get.fieldSelectors, get.sorts, offset(get), limit(get), exchange);
            return table ? formatData(channel, listing(body)) : body;
        }
        var selectors = selectors(get.selectors, get.fieldSelectors, table);
        selectors.setSorts(sorts(get.sorts));
        String offset = offset(get);
        String limit = limit(get);

        List<Object> results = new ArrayList<>();
        for (var target : ResourceTarget.parse(get.resources)) {
            // The client writes to the headers it is given, so each request needs its own.
            var headers = headers(exchange, get.passphrase);
            String kind = target.kind();
            String name = target.name();
            var reply = get.allNamespaces
                    ? name == null ? resources.listKindred(headers, get.apiVersion, kind, selectors, offset, limit)
                            : resources.listKindredResourcesWithName(headers, get.apiVersion, kind, name, selectors, offset, limit)
                    : name == null ? resources.list(headers, get.apiVersion, get.namespace, kind, selectors, offset, limit)
                            : resources.get(headers, get.apiVersion, get.namespace, kind, name, selectors);
            results.add(reply.getBody());
        }
        return table ? formatData(channel, results.stream().map(String::valueOf).collect(Collectors.joining("\n"))) : results;
    }

    /** Shows the revisions of a resource. */
    protected Object history(CommandLine.ParseResult parsed, History history, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(history.resource);
        var body = resources.listResourceLogs(headers(exchange, history.passphrase), history.apiVersion, history.namespace,
                target.kind(), target.name(), new ResourceSelectors(), revision(history.fromRevision),
                revision(history.toRevision), time("--since", history.since, true), time("--until", history.until, true),
                offset(history), limit(history)).getBody();
        if (!isText(history.format())) return body;
        var list = objectMapper.<JsonNode>valueToTree(body);
        if (ResourceTable.items(list).isEmpty()) {
            return formatData(channel, "No revisions of " + target
                    + " to show. IAC records them only where a ResourceLogPolicyBinding applies.");
        }
        return formatData(channel, ResourceTable.history(list) + more(list));
    }

    /** Lists the children of a resource. */
    protected Object children(CommandLine.ParseResult parsed, Children children, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(children.resource);
        boolean table = isText(children.format());
        var body = resources.listResourceChildren(headers(exchange, children.passphrase), children.apiVersion,
                children.namespace, target.kind(), children.kind, target.name(), selectors(null, null, table),
                offset(children), limit(children)).getBody();
        return table ? formatData(channel, String.valueOf(body)) : body;
    }

    /** Shows the parent of a resource. */
    protected Object parent(CommandLine.ParseResult parsed, Parent parent, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(parent.resource);
        boolean table = isText(parent.format());
        var body = resources.getResourceParent(headers(exchange, parent.passphrase), parent.apiVersion, parent.namespace,
                target.kind(), target.name(), selectors(null, null, table)).getBody();
        return table ? formatData(channel, String.valueOf(body)) : body;
    }

    /** Deletes named resources at once, and a whole kind or namespace only when confirmed. */
    protected Object delete(CommandLine.ParseResult parsed, Delete delete, Object content, Exchange exchange, String channel)
            throws Exception {
        boolean table = isText(delete.format());
        if (all(delete.resources)) return deleteNamespace(delete, exchange, channel);
        // Read every target before deleting anything.
        var targets = ResourceTarget.parse(delete.resources);
        boolean selective = delete.selectors != null || delete.fieldSelectors != null;
        if (selective && targets.getFirst().name() != null) {
            throw new BadRequestException("Use a selector with a kind, not with named resources.");
        }
        var selectors = selectors(delete.selectors, delete.fieldSelectors, false);
        var text = new ArrayList<String>();
        var results = new ArrayList<Object>();
        for (var target : targets) {
            var headers = headers(exchange, delete.passphrase);
            String kind = target.kind();
            if (target.name() != null) {
                results.add(resources.delete(headers, delete.apiVersion, delete.namespace, kind, target.name(), selectors).getBody());
                text.add("Deleted " + kind + "/" + target.name());
                continue;
            }
            Object body = delete.confirmed
                    ? resources.delete(headers, delete.apiVersion, delete.namespace, kind, selectors, null, null).getBody()
                    : resources.list(headers, delete.apiVersion, delete.namespace, kind, selectors, null, null).getBody();
            results.add(body);
            var list = objectMapper.<JsonNode>valueToTree(body);
            int count = ResourceTable.items(list).size();
            boolean more = ResourceTable.more(list);
            text.add((delete.confirmed ? "Deleted " : "Nothing deleted yet. This would delete ")
                    + count + " " + kind + (count == 1 ? " resource" : " resources") + " in " + place(delete.namespace)
                    + (count == 0 ? "." : ":\n" + ResourceTable.resources(list))
                    + (more ? "\nThere may be more. Run the command again after deleting these." : "")
                    + (delete.confirmed ? "" : "\nAny children go too. Add --yes to delete."));
        }
        return table ? formatData(channel, String.join("\n", text)) : results;
    }

    private Object deleteNamespace(Delete delete, Exchange exchange, String channel) throws Exception {
        var body = everything(delete, delete.selectors, delete.fieldSelectors, null, null, null, exchange);
        var list = objectMapper.<JsonNode>valueToTree(body);
        if (delete.confirmed) {
            // IAC deletes one page and then the namespace itself, which would strand the rest.
            if (ResourceTable.more(list)) {
                throw new BadRequestException("Namespace " + delete.namespace
                        + " has too many resources to delete at once. Delete them by kind first.");
            }
            body = resources.deleteNamespace(headers(exchange, delete.passphrase), delete.namespace,
                    new ResourceSelectors(), null, null).getBody();
        }
        if (!isText(delete.format())) return body;
        int count = ResourceTable.items(list).size();
        String resources = count + (count == 1 ? " resource" : " resources");
        return formatData(channel, delete.confirmed ? "Deleted namespace " + delete.namespace + " and " + resources + "."
                : "Nothing deleted yet. This would delete namespace " + delete.namespace + " and " + resources
                + (count == 0 ? "." : ":\n" + listing(body)) + "\nAdd --yes to delete.");
    }

    /** Adds or replaces labels. */
    protected Object label(CommandLine.ParseResult parsed, Label label, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(label.resource);
        // Without a key, IAC takes the whole map in one update.
        var body = resources.label(headers(exchange, label.passphrase), label.apiVersion, label.namespace, target.kind(),
                target.name(), null, new CreateResourcesRequest(pairs(label.pairs)), label.dryRun).getBody();
        return changed(channel, label, body, "Labelled " + target, label.dryRun);
    }

    /** Adds or replaces annotations. */
    protected Object annotate(CommandLine.ParseResult parsed, Annotate annotate, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(annotate.resource);
        var body = resources.annotate(headers(exchange, annotate.passphrase), annotate.apiVersion, annotate.namespace,
                target.kind(), target.name(), null, new CreateResourcesRequest(pairs(annotate.pairs)), annotate.dryRun).getBody();
        return changed(channel, annotate, body, "Annotated " + target, annotate.dryRun);
    }

    /** Renames a resource or moves it to another namespace. */
    protected Object move(CommandLine.ParseResult parsed, Move move, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(move.resource);
        var to = move.destination.split("/", -1);
        if (to.length > 2 || Arrays.stream(to).anyMatch(String::isBlank)) {
            throw new BadRequestException("Invalid destination: " + move.destination + ". Use NAME or NAMESPACE/NAME.");
        }
        var body = resources.move(headers(exchange, move.passphrase), move.apiVersion, move.namespace, target.kind(),
                target.name(), to.length == 2 ? to[0] : move.namespace, to[to.length - 1]).getBody();
        return changed(channel, move, body, "Moved " + target + " to " + move.destination, false);
    }

    /** Rewrites a resource with a transformer expression and saves it. */
    protected Object transform(CommandLine.ParseResult parsed, Transform transform, Object content, Exchange exchange,
                               String channel) throws Exception {
        var target = ResourceTarget.named(transform.resource);
        if (transform.expression.isBlank()) throw new BadRequestException("Empty expression.");
        var selectors = new ResourceSelectors();
        selectors.setOutputTransformers(List.of(transform.expression));
        var body = resources.transform(headers(exchange, transform.passphrase), transform.apiVersion, transform.namespace,
                target.kind(), target.name(), transform.dryRun, selectors).getBody();
        return changed(channel, transform, body, "Transformed " + target, transform.dryRun);
    }

    /** Runs an action that the resource's kind defines. */
    protected Object run(CommandLine.ParseResult parsed, Run run, Object content, Exchange exchange, String channel)
            throws Exception {
        var target = ResourceTarget.named(run.resource);
        // The bus reads these names as its own operations, which would skip --yes and --dry-run.
        if (BUILT_IN.contains(run.verb.toLowerCase(Locale.ROOT))) {
            throw new BadRequestException("Not an action: " + run.verb + ". Use the ctl command for it, if there is one.");
        }
        var headers = headers(exchange, run.passphrase);
        String apiVersion = run.apiVersion;
        if (run.eventType != null) {
            headers.put("ce-type", run.eventType);
            if (apiVersion == null) apiVersion = PublishRequest.API;
        }
        Object input = null;
        if (run.data != null) {
            input = structured(run.data, "json");
        } else if (run instanceof org.chthonios.cli.command.console.ctl.Run console && console.filepath != null) {
            input = structured(content, console.contentType);
        }
        var body = resources.execute(headers, apiVersion, run.namespace, target.kind(), target.name(), run.verb, input,
                run.dryRun).getBody();
        if (!isText(run.format())) return body;
        if (body == null) return changed(channel, run, null, "Ran " + run.verb + " on " + target, run.dryRun);
        return formatData(channel, body instanceof String text ? text
                : objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(body));
    }

    private Object changed(String channel, ResourceCommand command, Object body, String text, boolean dryRun) throws Exception {
        return isText(command.format()) ? formatData(channel, text + (dryRun ? " (dry run, nothing changed)" : "")) : body;
    }

    private static boolean all(String[] arguments) throws BadRequestException {
        if (!"all".equalsIgnoreCase(arguments[0])) return false;
        if (arguments.length > 1) throw new BadRequestException("Use all on its own.");
        return true;
    }

    /** Lists a namespace. IAC ignores selectors and sorting here, so refuse them rather than mislead the caller. */
    private Object everything(ResourceCommand command, List<String> labels, List<String> fields, List<String> sorts,
                              String offset, String limit, Exchange exchange) throws Exception {
        if (StringUtils.isBlank(command.namespace)) throw new BadRequestException("Use all with a namespace (-n).");
        if (labels != null || fields != null || sorts != null) {
            throw new BadRequestException("Selectors and sorting need a kind. They can't be used with all.");
        }
        return resources.listNamespace(headers(exchange, command.passphrase), command.namespace, new ResourceSelectors(),
                offset, limit).getBody();
    }

    private String listing(Object body) {
        var list = objectMapper.<JsonNode>valueToTree(body);
        return ResourceTable.resources(list) + more(list);
    }

    private static String more(JsonNode list) {
        return ResourceTable.more(list) ? "\nThere are more. Use --offset and --limit to see them." : "";
    }

    private static String place(String namespace) {
        return StringUtils.isBlank(namespace) ? "the default namespace" : "namespace " + namespace;
    }

    private static ResourceSelectors selectors(List<String> labels, List<String> fields, boolean table)
            throws BadRequestException {
        for (var given : Arrays.asList(labels, fields)) {
            // A blank selector would silently match everything.
            if (given != null && given.stream().anyMatch(StringUtils::isBlank)) throw new BadRequestException("Empty selector.");
        }
        var selectors = new ResourceSelectors();
        selectors.setLabelSelectors(labels);
        selectors.setFieldSelectors(fields);
        if (table) selectors.setOutputTransformers(List.of("ctl(get)"));
        return selectors;
    }

    private static List<String> sorts(List<String> given) throws BadRequestException {
        if (given == null) return null;
        var sorts = new ArrayList<String>();
        for (String sort : given) {
            var parts = sort.split(":", -1);
            String direction = parts.length == 1 ? "asc" : parts[1].toLowerCase(Locale.ROOT);
            if (parts.length > 2 || !parts[0].matches("\\S+") || !List.of("asc", "desc").contains(direction)) {
                throw new BadRequestException("Invalid sort: " + sort + ". Use FIELD or FIELD:desc.");
            }
            sorts.add(parts[0] + " " + direction);
        }
        return sorts;
    }

    private static String revision(Long revision) {
        return revision == null ? null : revision.toString();
    }

    private static String limit(PagedCommand command) throws BadRequestException {
        if (command.limit != null && command.limit < 1) throw new BadRequestException("--limit must be at least 1.");
        return command.limit == null ? null : command.limit.toString();
    }

    private static String offset(PagedCommand command) throws BadRequestException {
        if (command.offset != null && command.offset < 0) throw new BadRequestException("--offset can't be negative.");
        return command.offset == null ? null : command.offset.toString();
    }

    private Map<String, String> headers(Exchange exchange, String passphrase) throws Exception {
        var headers = getHeaders(exchange);
        if (StringUtils.isNotBlank(passphrase)) headers.put(IAM_PASSPHRASE, passphrase);
        return headers;
    }

    /**
     * Reads text in the format the caller names. The HTTP layer has already read content that arrived with its
     * own JSON or YAML content type.
     */
    private Object structured(Object content, String format) throws BadRequestException {
        if (!(content instanceof String text) || StringUtils.isEmpty(format)) return content;
        try {
            return switch (format) {
                case "json", "application/json" -> objectMapper.readValue(text, Object.class);
                case "yaml", "application/yaml" ->
                        objectMapper.readValues(yamlFactory.createParser(text), Object.class).readAll();
                case "text", "text/plain" -> text;
                default -> throw new BadRequestException("Unsupported input format: " + format + ". Use json or yaml.");
            };
        } catch (JacksonException invalid) {
            // The parser's own message quotes the input, which may hold secrets.
            var at = invalid.getLocation();
            throw new BadRequestException("The input is not valid " + StringUtils.removeStart(format, "application/")
                    + (at == null ? "." : " at line " + at.getLineNr() + "."));
        }
    }
}
