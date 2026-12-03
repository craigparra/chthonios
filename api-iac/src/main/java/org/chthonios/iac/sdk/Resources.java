package org.chthonios.iac.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.ResultList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.bus.Headers.IAC_NAME;
import static org.chthonios.core.conf.Properties.IAC_QUEUE_URI_SDK;

@Component
/**
 * Primary SDK client for the Chthonios IAC resource service.

 * <p>Provides typed methods for every IAC resource verb (apply, get, list, delete, annotate,
 * label, transform, move, execute, etc.) by sending {@link org.chthonios.core.model.RemoteExchange}
 * messages to the IAC service queue. This client is used by both the REST API layer and
 * internal services.</p>
 *
 * @since 1.0.0
 */
public class Resources extends AbstractClient {

    public static String VERB_APPLY = "apply";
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

    @Value(IAC_QUEUE_URI_SDK)
    protected String uri;
    @Value(CHTHONIOS_QUERY_LIMIT)
    private String queryLimit;

    public RemoteExchange<ResultList> applyResources(Object request, boolean dryRun) throws Exception {
        return applyResources(new HashMap<>(), new CreateResourcesRequest(request), dryRun);
    }

    public RemoteExchange<ResultList> applyResources(Map<String, String> headers, CreateResourcesRequest request, boolean dryRun) throws Exception {
        return applyResources(headers, null, null, null, null, null, request, dryRun);
    }

    public RemoteExchange<ResultList> applyResources(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String relationship, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_RELATIONSHIP, relationship);
        remoteExchange.setHeader(IAC_VERB, VERB_APPLY);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(dryRun));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> annotateResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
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

    public RemoteExchange<Object> labelResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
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

    public RemoteExchange<Object> transformResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, boolean dryRun, ResourceSelectors selectors) throws Exception {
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

    public RemoteExchange<Object> moveResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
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

    public RemoteExchange<Object> getResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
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

    public RemoteExchange<Object> listResources(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors) throws Exception {
        return listResources(headers, apiVersion, namespace, kind, selectors, "0", queryLimit);
    }

    public RemoteExchange<Object> listResources(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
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

    public RemoteExchange<Object> listNamespaceResources(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_NAMESPACE);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }


    public RemoteExchange<Object> listKindredResources(Map<String, String> headers, String kind, ResourceSelectors selectors) throws Exception {
        return this.listKindredResources(headers, kind, selectors, "0", this.queryLimit);
    }

    public RemoteExchange<Object> listKindredResources(Map<String, String> headers, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        return this.listKindredResources(headers, null, kind, selectors, offset, limit);
    }

    public RemoteExchange<Object> listKindredResources(Map<String, String> headers, String apiVersion, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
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

    public RemoteExchange<Object> deleteResource(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(headers);
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> execute(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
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

    public RemoteExchange<ResultList> deleteResources(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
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

    public RemoteExchange<Object> deleteNamespaceResources(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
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
