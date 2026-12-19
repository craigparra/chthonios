package org.chthonios.iac.sdk;

import tools.jackson.core.type.TypeReference;
import org.chthonios.core.sdk.AbstractClient;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.model.core.ResultList;
import org.chthonios.iac.service.publication.PublishRequest;
import org.chthonios.iac.service.scope.ScopeTransport;
import org.chthonios.core.lang.BadRequestException;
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

    @Value(IAC_QUEUE_URI_SDK)
    protected String uri;
    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private String queryLimit;

    public static final String IAC_BASIS = ScopeTransport.BASIS;
    public static final String IAC_OPERATION_ID = ScopeTransport.ID;

    private static boolean preview(Map<String,String> headers, boolean requested) throws BadRequestException {
        return headers == null || headers.keySet().stream().noneMatch(ScopeTransport::option)
                ? requested : requested | PublishRequest.preview(headers);
    }

    private static Map<String,String> requestHeaders(Map<String,String> headers) throws BadRequestException {
        if (headers == null || headers.keySet().stream().noneMatch(ScopeTransport::option)) return headers;
        ScopeTransport.options(headers);
        return new HashMap<>(headers);
    }

    /** Observes a set of scopes and returns a basis for a conditional change. */
    public RemoteExchange<Object> observe(Map<String,String> headers, Object body) throws Exception {
        return scope(headers, "observe", null, null, body);
    }

    /** Lists one page of a scope's members under an observed basis. */
    public RemoteExchange<Object> enumerate(Map<String,String> headers, String namespace, String name, Object body)
            throws Exception {
        return scope(headers, "enumerate", namespace, name, body);
    }

    private RemoteExchange<Object> scope(Map<String,String> headers, String verb, String namespace, String name,
                                         Object body) throws Exception {
        var options = ScopeTransport.options(headers);
        if (!java.util.Set.of(ScopeTransport.BASIS).containsAll(options.keySet()))
            throw new BadRequestException("InvalidRequest");
        var input = new RemoteExchange<>(body);
        input.setHeaders(new HashMap<>(headers));
        input.setHeader(IAC_API_VERSION, "iac.chthonios.org/v1");
        input.setHeader(IAC_KIND, "ResourceScope");
        input.setHeader(IAC_VERB, verb);
        if (namespace != null) input.setHeader(IAC_NAMESPACE, namespace);
        if (name != null) input.setHeader(IAC_NAME, name);
        return request(input, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Supply the existing IAC verb, selectors, operation ID and basis. Keep the exact same
     * wire body and options on replay. Upserts carry a CreateResourcesRequest. */
    public RemoteExchange<Object> conditional(Map<String,String> headers, Object body) throws Exception {
        var options = ScopeTransport.options(headers);
        if (!options.containsKey(IAC_BASIS) || !options.containsKey(IAC_OPERATION_ID) || !options.containsKey(IAC_VERB)
                || ScopeTransport.read(options.get(IAC_VERB))) throw new BadRequestException("InvalidRequest");
        var input = new RemoteExchange<>(body);
        input.setHeaders(new HashMap<>(headers));
        return request(input, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Creates or updates resources without extra headers. */
    public RemoteExchange<ResultList> insertOrUpdate(Object request, boolean dryRun) throws Exception {
        return insertOrUpdate(new HashMap<>(), new CreateResourcesRequest(request), dryRun);
    }

    /** Creates or updates the resources in a request. */
    public RemoteExchange<ResultList> insertOrUpdate(Map<String, String> headers, CreateResourcesRequest request, boolean dryRun) throws Exception {
        return insertOrUpdate(headers, null, null, null, null, null, request, dryRun);
    }

    /**
     * Creates or updates resources, optionally as children of a named parent. Refuses conditional options, which need
     * {@code conditional} to return a receipt.
     */
    public RemoteExchange<ResultList> insertOrUpdate(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String relationship, CreateResourcesRequest request, boolean dryRun) throws Exception {
        if (headers != null && headers.keySet().stream().anyMatch(ScopeTransport::option))
            throw new BadRequestException("Use conditional for an operation receipt");
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_RELATIONSHIP, relationship);
        remoteExchange.setHeader(IAC_VERB, VERB_INSERT_OR_UPDATE);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(preview(headers,dryRun)));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Sets one annotation, or a map of them, on a resource. */
    public RemoteExchange<Object> annotate(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_ANNOTATE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_ANNOTATION_KEY, key);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(preview(headers,dryRun)));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Sets one label, or a map of them, on a resource. */
    public RemoteExchange<Object> label(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String key, CreateResourcesRequest request, boolean dryRun) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(request);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_LABEL);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_LABEL_KEY, key);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(preview(headers,dryRun)));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Rewrites a resource with the output transformers in the selectors. */
    public RemoteExchange<Object> transform(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, boolean dryRun, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_TRANSFORM);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(preview(headers,dryRun)));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Renames a resource or moves it to another namespace. */
    public RemoteExchange<Object> move(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>();
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_MOVE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_TO_NAMESPACE, toNamespace);
        remoteExchange.setHeader(IAC_TO_NAME, toName);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Gets one resource, with the selectors applied to it. */
    public RemoteExchange<Object> get(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_GET);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }


    public RemoteExchange<Object> getResourceParent(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_GET_PARENT_RESOURCE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    public RemoteExchange<Object> listResourceChildren (Map<String, String> headers, String apiVersion, String namespace, String kind, String subkind, String name, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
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

    /** Lists the first page of a kind in a namespace, using the default page size. */
    public RemoteExchange<Object> list(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors) throws Exception {
        return list(headers, apiVersion, namespace, kind, selectors, "0", queryLimit);
    }

    /** Lists one page of a kind in a namespace. */
    public RemoteExchange<Object> list(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_LIST);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Lists one page of every resource in a namespace. */
    public RemoteExchange<Object> listNamespace(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_LIST_NAMESPACE);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }


    /** Lists the first page of a kind across namespaces, using the default page size. */
    public RemoteExchange<Object> listKindred(Map<String, String> headers, String kind, ResourceSelectors selectors) throws Exception {
        return this.listKindred(headers, kind, selectors, "0", this.queryLimit);
    }

    /** Lists one page of a kind across namespaces. */
    public RemoteExchange<Object> listKindred(Map<String, String> headers, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        return this.listKindred(headers, null, kind, selectors, offset, limit);
    }

    /** Lists one page of a kind in a given API version across namespaces. */
    public RemoteExchange<Object> listKindred(Map<String, String> headers, String apiVersion, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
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

    /** Lists one page of the resources with a given kind and name across namespaces. */
    public RemoteExchange<Object> listKindredResourcesWithName(Map<String, String> headers, String apiVersion, String kind, String name, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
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
        remoteExchange.setHeaders(requestHeaders(headers));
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

    /** Deletes one resource. */
    public RemoteExchange<Object> delete(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, ResourceSelectors selectors) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    // Only the receiving registry can resolve every alias. In the IAC API, publish belongs
    // to CloudEventDestination. Check the original selectors before replacing any headers.
    private static boolean destinationPublish(Map<String, String> headers, String apiVersion, String verb) {
        boolean iac = PublishRequest.API.equals(apiVersion);
        boolean publish = PublishRequest.VERB.equalsIgnoreCase(verb);
        if (headers != null) {
            for (var header : headers.entrySet()) {
                if (IAC_API_VERSION.equalsIgnoreCase(header.getKey())) iac |= PublishRequest.API.equals(header.getValue());
                if (IAC_VERB.equalsIgnoreCase(header.getKey())) publish |= PublishRequest.VERB.equalsIgnoreCase(header.getValue());
            }
        }
        return iac && publish;
    }

    public RemoteExchange<Object> execute(Map<String, String> headers, String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
        if (destinationPublish(headers, apiVersion, verb)) {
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
        } else if ("fire".equals(verb) && (apiVersion == null || apiVersion.isEmpty() || PublishRequest.API.equals(apiVersion))) {
            // A remote RuleSet may be named by an alias. Preserve its preview before setting the SDK header.
            headers = headers == null ? new HashMap<>() : new HashMap<>(headers);
            dryRun |= PublishRequest.preview(headers);
            headers.keySet().removeIf(IAC_DRY_RUN::equalsIgnoreCase);
        }
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(context);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, verb);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(IAC_NAME, name);
        remoteExchange.setHeader(IAC_DRY_RUN, String.valueOf(preview(headers,dryRun)));
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Deletes one page of the resources of a kind in a namespace. */
    public RemoteExchange<ResultList> delete(Map<String, String> headers, String apiVersion, String namespace, String kind, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
        remoteExchange.setHeader(IAC_VERB, VERB_DELETE_COLLECTION);
        remoteExchange.setHeader(IAC_API_VERSION, apiVersion);
        remoteExchange.setHeader(IAC_NAMESPACE, namespace);
        remoteExchange.setHeader(IAC_KIND, kind);
        remoteExchange.setHeader(CHTHONIOS_QUERY_OFFSET, offset);
        remoteExchange.setHeader(CHTHONIOS_QUERY_LIMIT, limit);
        return request(remoteExchange, new RemoteExchange<>(), new TypeReference<>(){});
    }

    /** Deletes one page of the resources in a namespace. */
    public RemoteExchange<Object> deleteNamespace(Map<String, String> headers, String namespace, ResourceSelectors selectors, String offset, String limit) throws Exception {
        RemoteExchange<Object> remoteExchange = new RemoteExchange<>(selectors);
        remoteExchange.setHeaders(requestHeaders(headers));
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
