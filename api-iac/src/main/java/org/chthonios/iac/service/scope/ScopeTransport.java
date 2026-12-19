package org.chthonios.iac.service.scope;

import org.chthonios.core.lang.*;
import org.chthonios.iac.model.core.ResourceScopeSpec;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.chthonios.iac.service.publication.PublishRequest;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;
import java.util.concurrent.Callable;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Shared wire projections. The IAM principal comes only from the checked caller context. */
@Component
public final class ScopeTransport {
    public static final String BASIS = "x-chth-iac-basis";
    public static final String ID = "x-chth-iac-operation-id";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final BasisService bases;
    private final ScopePages pages;
    private final ConditionalCommit commits;
    private final ResourceAuthenticator auth;

    ScopeTransport(BasisService bases, ScopePages pages, ConditionalCommit commits, ResourceAuthenticator auth) {
        this.bases = bases;
        this.pages = pages;
        this.commits = commits;
        this.auth = auth;
    }

    /** Returns whether a header is one of the conditional options. */
    public static boolean option(String key) {
        return BASIS.equalsIgnoreCase(key) || ID.equalsIgnoreCase(key);
    }

    /** Returns whether a verb reads a scope. */
    public static boolean read(String verb) {
        return "observe".equals(verb) || "enumerate".equals(verb);
    }

    /** Reject duplicates before Camel's case-insensitive header lookup can collapse them. */
    public static Map<String,String> options(Map<String,?> headers) throws BadRequestException {
        var result = new TreeMap<String,String>();
        for (var entry : headers.entrySet()) {
            String key = entry.getKey().toLowerCase(Locale.ROOT);
            if (key.equals(CORRELATION_ID)) continue;
            if (CHTHONIOS_QUERY_LIMIT.equals(key) || CHTHONIOS_QUERY_OFFSET.equals(key))
                throw new BadRequestException("InvalidRequest");
            if (!key.startsWith("x-chth-iac-") && !PublishRequest.HEADERS.contains(key)) continue;
            Object value = entry.getValue();
            if (value instanceof Boolean && Set.of(IAC_DRY_RUN, "dryrun", "drrun").contains(key)) value = value.toString();
            if (!(value instanceof String text) || text.contains(",") || text.isBlank() && !key.equals(IAC_NAMESPACE)
                    || result.put(key, text) != null) throw new BadRequestException("InvalidRequest");
        }
        return result;
    }

    private static Map<String,String> address(Address key) {
        return Map.of("apiVersion", key.type().apiVersion(), "kind", key.type().kind(),
                "namespace", key.namespace(), "name", key.name());
    }

    private static void fields(JsonNode node, String... allowed) {
        require(node.isObject() && Set.of(allowed).containsAll(node.propertyNames()), "Invalid fields");
    }

    /** Observes or enumerates scopes for a request, refusing unexpected headers or fields. */
    public Object read(Map<String,String> headers, String body) throws Exception {
        require(ScopeCatalog.SCOPE.apiVersion().equals(headers.get(IAC_API_VERSION))
                && ScopeCatalog.SCOPE.kind().equals(headers.get(IAC_KIND)), "Expected qualified scope");
        String verb = headers.get(IAC_VERB);
        auth.requireCaller("get");
        var input = JSON.readTree(body);
        if ("observe".equals(verb)) {
            require(Set.of(IAC_API_VERSION,IAC_KIND,IAC_VERB).containsAll(headers.keySet()), "Unexpected selector");
            fields(input, "scopes");
            var refs = input.required("scopes");
            require(refs.isArray() && !refs.isEmpty(), "Expected scope vector");
            var keys = new HashSet<Address>();
            for (var ref : refs) {
                fields(ref,"apiVersion","kind","namespace","name");
                for (var value : ref) require(value.isString(), "Expected address string");
                require(keys.add(ScopeDeclarations.address(JSON.treeToValue(ref, ResourceScopeSpec.Ref.class))),
                        "Repeated scope");
            }
            var basis = bases.acquire(keys);
            return Map.of("context", bases.context(), "token", basis.token(), "expiresAt", basis.expiresAt().toString(),
                    "entries", basis.entries().stream().map(entry -> Map.of("scope", address(entry.scope()),
                            "instance", entry.instance(), "definition", entry.definition(),
                            "generation", entry.generation(), "revision", entry.revision())).toList());
        }
        require("enumerate".equals(verb) && Set.of(IAC_API_VERSION,IAC_KIND,IAC_VERB,IAC_NAMESPACE,IAC_NAME,BASIS)
                .containsAll(headers.keySet()), "Unexpected selector");
        fields(input,"cursor","limit");
        var limit = input.required("limit");
        require(limit.isIntegralNumber() && limit.canConvertToInt() && limit.intValue() > 0, "Invalid page size");
        if (input.has("cursor")) require(input.get("cursor").isString(), "Invalid cursor");
        var scope = new Address(ScopeCatalog.SCOPE, headers.get(IAC_NAMESPACE), headers.get(IAC_NAME));
        var page = pages.read(headers.get(BASIS), scope,
                Optional.ofNullable(input.get("cursor")).map(JsonNode::stringValue), limit.intValue());
        var result = new LinkedHashMap<String,Object>();
        result.put("members",page.members().stream().map(item -> Map.of("address",address(item.address()),
                "revision",item.revision(),"body",item.body(),"digest",item.digest())).toList());
        result.put("coverage",page.coverage().name().toLowerCase(Locale.ROOT));
        page.cursor().ifPresent(cursor -> result.put("cursor",cursor));
        return result;
    }

    /**
     * Runs a change as a conditional operation, using its basis and operation ID. Refuses reads and deletion of a
     * collection.
     */
    public Object use(Map<String,String> headers, Object route, byte[] body, Callable<Void> work) throws Exception {
        String verb = headers.get(IAC_VERB);
        String id = headers.get(ID);
        String basis = headers.get(BASIS);
        require(basis != null && !basis.isBlank() && id != null && !id.isBlank() && id.length() <= 512
                && !id.equals(basis), "Invalid conditional options");
        require(verb != null && !read(verb) && !verb.startsWith("list") && !verb.startsWith("get")
                && !Set.of("delete-collection","delete-namespace").contains(verb), "Unsupported conditional route");
        var allowed = new HashSet<>(Set.of(BASIS,ID,IAC_VERB,IAC_DRY_RUN,"dryrun","drrun",
                IAC_API_VERSION,IAC_KIND,IAC_NAMESPACE,IAC_NAME));
        switch (verb) {
            case "annotate" -> allowed.add(IAC_ANNOTATION_KEY);
            case "label" -> allowed.add(IAC_LABEL_KEY);
            case "move" -> allowed.addAll(List.of(IAC_TO_NAMESPACE,IAC_TO_NAME));
            case "publish" -> allowed.addAll(List.of("ce-type","ce-verb"));
        }
        require(allowed.containsAll(headers.keySet()), "Unexpected selector");
        boolean preview = PublishRequest.preview(headers);
        auth.requireCaller("create");
        Address target = null;
        if ("insert-or-update".equals(verb)) {
            require(Collections.disjoint(headers.keySet(),Set.of(IAC_NAME,IAC_KIND,IAC_API_VERSION,IAC_NAMESPACE,
                    IAC_RELATIONSHIP)), "Unsupported owner");
        } else {
            ScopeTypes.exact(headers.get(IAC_API_VERSION));
            ScopeTypes.exact(headers.get(IAC_KIND));
            ScopeTypes.exact(headers.get(IAC_NAME));
            target = new Address(new TypeKey(headers.get(IAC_API_VERSION),headers.get(IAC_KIND)),
                    headers.get(IAC_NAMESPACE),headers.get(IAC_NAME));
        }
        var request = new Request(id, verb, target, Optional.of(basis), preview);
        ThreadLocalState.headers.get().put(IAC_DRY_RUN, String.valueOf(preview));
        var receipt = commits.execute(request, JSON.writeValueAsBytes(List.of(route, new TreeMap<>(headers), body)), work);
        if (receipt.isEmpty()) return Map.of("dryRun",true);
        return Map.of("operationId",receipt.get().operationId(),"issuedAt",receipt.get().issuedAt().toString());
    }

    /** The HTTP status and code of a refused scope request. */
    public record Failure(int status, String code) {}
    /** Returns the status and code for an error, without its details. */
    public static Failure failure(Exception error) {
        return switch (error) {
            case RestartTraversal ignored -> new Failure(409,"RestartTraversal");
            case InvalidBasis ignored -> new Failure(409,"InvalidBasis");
            case UnavailablePolicy ignored -> new Failure(409,"InvalidBasis");
            case InvalidCredentialException ignored -> new Failure(401,"Unauthorized");
            case UnauthorisedAccessException ignored -> new Failure(403,"Forbidden");
            default -> new Failure(400,"InvalidRequest");
        };
    }
}
