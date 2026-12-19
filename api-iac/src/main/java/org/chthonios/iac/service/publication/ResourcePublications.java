package org.chthonios.iac.service.publication;

import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.model.core.ApiGroupSpec;
import org.chthonios.iac.model.core.CustomResourceDefinitionSpec;
import org.chthonios.iac.model.core.GlobalMetadata;
import org.chthonios.iac.model.core.Namespace;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.model.core.ResourceEventContext;
import org.chthonios.iac.service.controller.ResourceController;
import org.chthonios.knative.model.Publication;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.*;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.chthonios.core.bus.Headers.*;

/** Shared IAC payload boundary. Never serialise the exchange itself or an execution context. */
@Component
public class ResourcePublications {
    private final ObjectMapper mapper;
    private final String source;
    private final AtomicLong rejected = new AtomicLong();

    /**
     * Creates the event builder for this deployment's CloudEvent source, refusing content types that could leak
     * private data.
     */
    public ResourcePublications(ObjectMapper mapper, @Value("${chthonios.service.iac.knative.producer.source:}") String source) {
        this.source = source;
        // Block live nested objects wherever Jackson encounters them, including inside custom specs.
        ValueSerializer<Object> reject = new ValueSerializer<>() {
            @Override
            public void serialize(Object value, JsonGenerator generator, SerializationContext context) {
                throw new IllegalArgumentException("Private execution data");
            }
        };
        var guard = new SimpleModule().addSerializer(ResourceEventContext.class, reject)
                .addSerializer(AuthenticationDetails.class, reject);
        this.mapper = mapper.rebuild().addModule(guard).build();
    }

    /** Returns the CloudEvent type of a resource kind: the reversed API group, the version and the kind. */
    public static String nativeType(String apiVersion, String kind) {
        var parts = apiVersion.split("/", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank() || kind == null || kind.isBlank()) {
            throw new IllegalArgumentException("Expected a qualified resource kind");
        }
        return String.join(".", Arrays.asList(parts[0].split("\\.")).reversed()) + "." + parts[1] + "." + kind;
    }

    /** Returns this deployment's CloudEvent source. */
    public String source() {
        return source;
    }

    // Built-in controllers do not all have ApiGroup entries. Legacy unqualified controllers
    // have no native wire type. Read all dynamic registrations in one statement to avoid
    // stale caches and missing rows when another transaction deletes an earlier page.
    /** Returns whether an event type belongs to a resource kind, so callers cannot publish it themselves. */
    boolean reserved(String type, ListableBeanFactory beans, JdbcTemplate jdbc, int limit) {
        for (var controller : beans.getBeansOfType(ResourceController.class).values()) {
            var api = controller.getApiVersion();
            if (api.contains("/") && type.equals(nativeType(api, controller.getKind()))) return true;
        }
        String sql = """
                select kind, name_val, spec from resources
                where api_version = 'iac.chthonios.org/v1' and kind in ('apigroup', 'customresourcedefinition')
                """;
        var rows = limit == 0 ? jdbc.queryForList(sql) : jdbc.queryForList(sql + " limit ?", limit + 1L);
        if (limit != 0 && rows.size() > limit) throw new IllegalStateException("Publication registration limit");
        for (var row : rows) {
            var spec = (byte[]) row.get("spec");
            if ("customresourcedefinition".equals(row.get("kind"))) {
                var definition = mapper.readValue(spec, CustomResourceDefinitionSpec.class);
                if (type.equals(nativeType(definition.getApiVersion(), definition.getKind()))) return true;
            } else {
                // An ApiGroup can exist before any version or resource is registered.
                var group = spec == null ? null : mapper.readValue(spec, ApiGroupSpec.class);
                if (group == null || group.getVersions() == null) continue;
                for (var version : group.getVersions()) {
                    if (version.getResources() == null) continue;
                    var api = row.get("name_val") + "/" + version.getPath();
                    for (var resource : version.getResources()) {
                        if (type.equals(nativeType(api, resource.getKind()))) return true;
                    }
                }
            }
        }
        return false;
    }

    /** Converts content to JSON that is safe to publish. Refuses invalid or private content and counts the refusal. */
    public JsonNode safeData(Object content) {
        try {
            JsonNode data = mapper.valueToTree(content);
            if (content instanceof Resource resource && data.path("metadata") instanceof ObjectNode metadata) {
                // The SQL key for both a global resource and the default namespace is "".
                if (resource.getMetadata() instanceof GlobalMetadata) metadata.remove("namespace");
                else metadata.put("namespace", Namespace.normalise(resource.getMetadata().getNamespace()));
            }
            check(data);
            return data;
        } catch (RuntimeException unsafe) {
            rejected.incrementAndGet();
            // Mapping errors can contain input values.
            throw new IllegalArgumentException("Invalid or private publication data");
        }
    }

    /** Returns how many times content was refused. */
    public long rejectionCount() {
        return rejected.get();
    }

    // A stored Event can contain the JSON form of the objects above. Match the context and
    // both generations of IAM grants by shape, allowing ordinary domain fields named context.
    private static void check(JsonNode data) {
        if (data.isPojo() || data.isMissingNode()) throw new IllegalArgumentException();
        if (data.isObject()) {
            var keys = new HashSet<String>();
            for (var entry : data.properties()) {
                var name = entry.getKey().toLowerCase(Locale.ROOT);
                String key = name.replace("-", "").replace("_", "");
                if (name.startsWith("x-chth-iam-") || key.equals("authenticationdetails")
                        || key.equals("executecontext") || key.equals("executeresult")
                        || key.equals("passphrase") || name.equals(IAC_EVENT_EXEC_CONTEXT)
                        || name.equals(IAC_EVENT_EXEC_RESULT)) throw new IllegalArgumentException();
                keys.add(key);
                check(entry.getValue());
            }
            if (keys.containsAll(List.of("resource", "timestamp", "verb", "id"))
                    || keys.contains("subject") && keys.contains("audience")
                    && (keys.contains("realm") || keys.contains("roles") || keys.contains("expires"))) {
                throw new IllegalArgumentException();
            }
        } else if (data.isArray()) {
            data.forEach(ResourcePublications::check);
        }
    }

    /** Builds the CloudEvent for a change to a resource. */
    public Publication nativeEvent(Resource resource, Map<String, Object> headers) {
        if (source.isBlank()) throw new IllegalStateException("Missing IAC publication source");
        var data = safeData(resource);
        var metadata = resource.getMetadata();
        var id = (String) headers.get(IAC_EVENT_ID);
        var verb = (String) headers.get(IAC_EVENT_VERB);
        var correlation = (String) headers.get(CORRELATION_ID);
        if (correlation == null || correlation.isBlank()) correlation = UUID.randomUUID().toString();
        var extensions = new HashMap<String, String>();
        extensions.put("ce-verb", verb);
        extensions.put(IAC_EVENT_VERB, verb);
        extensions.put(IAC_EVENT_ID, id);
        extensions.put(IAC_EVENT_TIMESTAMP, (String) headers.get(IAC_EVENT_TIMESTAMP));
        extensions.put(IAC_EVENT_API_VERSION, resource.getApiVersion());
        extensions.put(IAC_EVENT_KIND, resource.getKind());
        extensions.put(IAC_EVENT_NAME, metadata.getName());
        if (headers.get(IAC_EVENT_RESOURCE_ID) instanceof String resourceId && !resourceId.isBlank()) {
            extensions.put(IAC_EVENT_RESOURCE_ID, resourceId);
        }
        String namespace = data.at("/metadata/namespace").asString(null);
        if (namespace != null) extensions.put(IAC_EVENT_NAMESPACE, namespace);
        return new Publication(source, id, nativeType(resource.getApiVersion(), resource.getKind()),
                correlation, extensions, data);
    }

    /** Returns whether this deployment has a CloudEvent source. */
    public boolean configured() {
        return !source.isBlank();
    }
}
