package org.chthonios.iac.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.ResultList;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.publication.PublishRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Locale;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.bus.Headers.IAC_NAME;
import static org.chthonios.core.conf.Properties.DATABASE_QUERY_LIMIT_DEFAULT;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_URI_SDK;

@Component
/**
 * Primary SDK client for the Chthonios IAC resource service.

 * <p>Provides typed methods for every IAC resource verb (insert-or-update, get, list, delete, annotate,
 * label, transform, move, execute, etc.) by sending {@link org.chthonios.core.model.RemoteExchange}
 * messages to the IAC service queue. This client is used by both the REST API layer and
 * internal services.</p>
 *
 * @since 1.0.0
 */
public class Resources extends AbstractClient {

    public static final String VERB_INSERT_OR_UPDATE = "insert-or-update";
    public static String VERB_GET = "get";
    public static String VERB_GET_PARENT_RESOURCE = "get-parent-resource";
    public static String VERB_ANNOTATE = "annotate";
    public static String VERB_LABEL = "label";
    public static String VERB_TRANSFORM = "transform";
    public static String VERB_MOVE = "move";
    public static String VERB_LIST = "list";
    public static String VERB_LIST_SUBRESOURCES = "list-sub-resources";
    public static String VERB_LIST_NAMESPACE = "list-namespace";
    public static String VERB_LIST_KIND = "list-kind";
    public static String VERB_LIST_KIND_WITH_NAME = "list-kind-with-name";
    public static String VERB_LIST_RESOURCE_LOGS = "list-resource-logs";
    public static String VERB_DELETE = "delete";
    public static String VERB_DELETE_COLLECTION = "delete-collection";
    public static String VERB_DELETE_NAMESPACE = "delete-namespace";

    @Autowired(required = false)
    private ResourceRegistry registry;

    @Value(IAC_QUEUE_URI_SDK)
    protected String uri;
    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private String queryLimit;

    public RemoteExchange<ResultList> insertOrUpdate(Object request, boolean dryRun) throws Exception {
        return insertOrUpdate(new HashMap<>(), new CreateResourcesRequest(request), dryRun);
    }

    public RemoteExchange<ResultList> insertOrUpdate(Map<String, String> headers, CreateResourcesRequest request, boolean dryRun) throws Exception {
        return insertOrUpdate(headers, null, null, null, null, null, request, dryRun);
    }

    public RemoteExchange<ResultList> insertOrUpdate(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String relationship, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_RELATIONSHIP, relationship);
        remoteExchange.setHeader(IAC_VERB, VERB_INSERT_OR_UPDATE);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> annotate(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_ANNOTATE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_ANNOTATION_KEY, key);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> label(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LABEL);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_LABEL_KEY, key);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> transform(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, boolean dryRun, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_TRANSFORM);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> move(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_MOVE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_TO_NAMESPACE, toNamespace);
        remoteExchange.setHeader(IAC_TO_NAME, toName);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> get(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_GET);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }


    public RemoteExchange<Object> getResourceParent(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_GET_PARENT_RESOURCE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> listResourceChildren (Map<String, String> headers, String apiVersion, String namespace, String kind, String subkind, String name, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_SUBRESOURCES);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_SUB_KIND, subkind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> list(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors) throws Exception {
        return list(headers, apiVersion, namespace, kind, selectors, "0", queryLimit);
    }

    public RemoteExchange<Object> list(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> listNamespace(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_NAMESPACE);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }


    public RemoteExchange<Object> listKindred(Map<String, String> headers, String kind, ResourceSelectors selectors) throws Exception {
        return this.listKindred(headers, kind, selectors, "0", this.queryLimit);
    }

    public RemoteExchange<Object> listKindred(Map<String, String> headers, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        return this.listKindred(headers, null, kind, selectors, offset, limit);
    }

    public RemoteExchange<Object> listKindred(Map<String, String> headers, String apiVersion, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_KIND);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> listKindredResourcesWithName(Map<String, String> headers, String kind, String name, ResourceSelectors selectors) throws Exception {
        return this.listKindredResourcesWithName(headers, kind, name, selectors, "0", this.queryLimit);
    }


    public RemoteExchange<Object> listKindredResourcesWithName(Map<String, String> headers, String kind, String name, ResourceSelectors selectors, String offset, String limit) throws Exception {
        return this.listKindredResourcesWithName(headers, null, kind, name, selectors, offset, limit);
    }

    public RemoteExchange<Object> listKindredResourcesWithName(Map<String, String> headers, String apiVersion, String kind, String name, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_KIND_WITH_NAME);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> listResourceLogs(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors, String start, String end, String from, String to, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_RESOURCE_LOGS);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_REVISION_START, start);
        remoteExchange.setHeader(IAC_REVISION_END, end);
        remoteExchange.setHeader(IAC_TIMESTAMP_FROM, from);
        remoteExchange.setHeader(IAC_TIMESTAMP_TO, to);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> delete(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    private boolean destinationKind(String kind) throws Exception {
        if (kind == null) return false;
        if (registry != null) return PublishRequest.KIND.equalsIgnoreCase(registry.getCanonicalKind(kind));
        // Standalone SDK clients have only the built-in aliases.
        return switch (kind.toLowerCase(Locale.ROOT)) {
            case "cloudeventdestination", "cloudeventdestinations", "cloud-event-destination", "cloud-event-destinations" -> true;
            default -> false;
        };
    }

    private boolean destinationPublish(Map<String, String> headers, String apiVersion, String kind, String verb) throws Exception {
        if (headers == null) headers = Map.of();
        if (!PublishRequest.VERB.equalsIgnoreCase(verb) && headers.entrySet().stream()
                .noneMatch(e -> IAC_VERB.equalsIgnoreCase(e.getKey()) && PublishRequest.VERB.equalsIgnoreCase(e.getValue()))) {
            return false;
        }
        if (apiVersion != null && !PublishRequest.API.equals(apiVersion) && headers.entrySet().stream()
                .noneMatch(e -> IAC_API_VERSION.equalsIgnoreCase(e.getKey()) && PublishRequest.API.equals(e.getValue()))) {
            return false;
        }
        if (destinationKind(kind)) return true;
        for (var entry : headers.entrySet()) {
            if (IAC_KIND.equalsIgnoreCase(entry.getKey()) && destinationKind(entry.getValue())) return true;
        }
        return false;
    }

    public RemoteExchange<Object> execute(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
        if (destinationPublish(headers, apiVersion, kind, verb)) {
            headers = headers == null ? new HashMap<>() : new HashMap<>(headers);
            var metadata = PublishRequest.metadata(headers);
            PublishRequest.selector(verb, metadata.get(IAC_VERB));
            apiVersion = PublishRequest.selector(apiVersion, metadata.get(IAC_API_VERSION));
            namespace = PublishRequest.selector(namespace, metadata.get(IAC_NAMESPACE));
            kind = PublishRequest.selector(kind, metadata.get(IAC_KIND));
            name = PublishRequest.selector(name, metadata.get(IAC_NAME));
            dryRun |= PublishRequest.preview(metadata);
            headers.keySet().removeIf(key -> PublishRequest.HEADERS.contains(key.toLowerCase(Locale.ROOT)));
            headers.putAll(metadata);
        } else if (PublishRequest.API.equals(apiVersion) && PublishRequest.VERB.equals(verb) && headers != null) {
            // A remote IAC registry can know a destination alias the client hasn't seen.
            // Do not overwrite an existing preview before the receiving route resolves the kind.
            headers = new HashMap<>(headers);
            for (var header : headers.entrySet()) {
                if (IAC_DRY_RUN.equalsIgnoreCase(header.getKey())) dryRun |= PublishRequest.preview(header.getValue());
            }
        }
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(context);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, verb);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<ResultList> delete(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE_COLLECTION);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> deleteNamespace(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE_NAMESPACE);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    protected String getRemoteUri() {
        return this.uri;
    }
}
