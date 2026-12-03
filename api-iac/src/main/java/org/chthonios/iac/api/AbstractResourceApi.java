package org.chthonios.iac.api;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.iac.sdk.Resources;
import org.chthonios.iac.model.core.CreateResourcesRequest;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.ResourceRegistry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;

import static org.chthonios.core.bus.Headers.*;

/**
 * Abstract base class for IAC REST API controllers.
 *
 * <p>Extends the core {@link org.chthonios.core.api.AbstractApi} with IAC-specific
 * helpers for dispatching resource operations (get, list, apply, annotate, label, transform,
 * delete, execute) to the {@link Resources} SDK client.
 * Handles request header extraction, selector building, and HTTP response content-type
 * negotiation.</p>
 *
 * @since 1.0.0
 */
@Component
public class AbstractResourceApi extends AbstractApi {

    @Autowired
    protected Resources resources;

    @Autowired
    protected ResourceRegistry resourceRegistry;

    @Autowired
    protected ObjectMapper objectMapper;

    protected Object getResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.getResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request)
                )).getBody();
    }

    protected Object annotateResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String key, Object input, boolean dryRun) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.annotateResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        request.getHeader(IAC_ANNOTATION_KEY) != null ? request.getHeader(IAC_ANNOTATION_KEY) : key,
                        new CreateResourcesRequest(input, this.getSelectors(request)),
                        dryRun
                )).getBody();
    }

    protected Object labelResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String key, Object input, boolean dryRun) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.labelResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        request.getHeader(IAC_LABEL_KEY) != null ? request.getHeader(IAC_LABEL_KEY) : key,
                        new CreateResourcesRequest(input, this.getSelectors(request)),
                        dryRun
                )).getBody();
    }

    protected Object transformResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, boolean dryRun) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.transformResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                         dryRun,
                        this.getSelectors(request)
                )).getBody();
    }

    protected Object moveResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.moveResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        request.getHeader(IAC_TO_NAMESPACE) != null ? request.getHeader(IAC_TO_NAMESPACE) : toNamespace,
                        request.getHeader(IAC_TO_NAME) != null ? request.getHeader(IAC_TO_NAME) : toName
                )).getBody();
    }

    protected Object listResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listResources(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listSubResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String name, String kind, String subkind, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listResourceChildren(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_SUB_KIND) : subkind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listParentResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String name, String kind) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.getResourceParent(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request)
                )).getBody();
    }


    protected Object deleteResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.deleteResource(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request)
                )).getBody();
    }

    protected Object executeResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String verb, Object context, boolean dryRun) throws Exception {
        Object result = resources.execute(
                getHeaders(request,true),
                request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                request.getHeader(IAC_VERB) != null ? request.getHeader(IAC_VERB) : verb,
                context,
                request.getHeader(IAC_DRY_RUN) != null ? Boolean.parseBoolean(request.getHeader(IAC_DRY_RUN)) : dryRun
        );

        if (result instanceof RemoteExchange<?> remoteExchange) {
            String ct = remoteExchange.getHeader(CONTENT_TYPE);
            if (StringUtils.isNotEmpty(ct))
                remoteExchange.setHeader("Content-Type", ct);

            result = setHttpResponseHeaders(
                    response,
                    remoteExchange
            ).getBody();

            // This accounts for producers that may return a RemoteExchange inside a RemoteExchange
            try {
                var converted = objectMapper.convertValue(result, new TypeReference<RemoteExchange<Object>>() {
                });
                if (converted.getHeaders() != null && converted.getBody() != null){
                    result = setHttpResponseHeaders(
                            response,
                            converted
                    ).getBody();
                }
            } catch (Exception e) {
                //ignore
            }
        }
        return result;
    }


    protected Object deleteResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.deleteResources(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listNamespaceResources(HttpServletRequest request, HttpServletResponse response, String namespace, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listNamespaceResources(
                        getHeaders(request,true),
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listKindredResources(HttpServletRequest request, HttpServletResponse response, String kind, String offset, String limit) throws Exception {
        return listKindredResources(request, response, null, kind, offset, limit);
    }

    protected Object listKindredResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String kind, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listKindredResources(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listKindredResourcesWithName(HttpServletRequest request, HttpServletResponse response, String kind, String name, String offset, String limit) throws Exception {
        return listKindredResourcesWithName(request, response, null, kind, name, offset, limit);
    }

    protected Object listKindredResourcesWithName(HttpServletRequest request, HttpServletResponse response, String apiVersion, String kind, String name, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listKindredResourcesWithName(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object listResourceLogs(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String start, String end, String from, String to, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.listResourceLogs(
                        getHeaders(request,true),
                        request.getHeader(IAC_API_VERSION) != null ? request.getHeader(IAC_API_VERSION) : apiVersion,
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        request.getHeader(IAC_KIND) != null ? request.getHeader(IAC_KIND) : kind,
                        request.getHeader(IAC_NAME) != null ? request.getHeader(IAC_NAME) : name,
                        this.getSelectors(request),
                        request.getHeader(IAC_REVISION_START) != null ? request.getHeader(IAC_REVISION_START) : start,
                        request.getHeader(IAC_REVISION_END) != null ? request.getHeader(IAC_REVISION_END) : end,
                        request.getHeader(IAC_TIMESTAMP_FROM) != null ? request.getHeader(IAC_TIMESTAMP_FROM) : from,
                        request.getHeader(IAC_TIMESTAMP_TO) != null ? request.getHeader(IAC_TIMESTAMP_TO) : to,
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected Object deleteNamespaceResources(HttpServletRequest request, HttpServletResponse response, String namespace, String offset, String limit) throws Exception {
        return setHttpResponseHeaders(
                response,
                resources.deleteNamespaceResources(
                        getHeaders(request,true),
                        request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace,
                        this.getSelectors(request),
                        request.getHeader(CHTHONIOS_QUERY_OFFSET) != null ? request.getHeader(CHTHONIOS_QUERY_OFFSET) : offset,
                        request.getHeader(CHTHONIOS_QUERY_LIMIT) != null ? request.getHeader(CHTHONIOS_QUERY_LIMIT) : limit
                )).getBody();
    }

    protected ResourceSelectors getSelectors(HttpServletRequest request) {
        var labels = new ArrayList<String>();
        var fields = new ArrayList<String>();
        var output = new ArrayList<String>();
        var filters = new ArrayList<String>();
        var sorts = new ArrayList<String>();

        //add query parameter as tuples, or singles
        var queryParams = request.getParameterMap().entrySet().stream().toList();

        for (var tuple : queryParams) {
            var key = tuple.getKey();
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("selector".equals(key) || "l".equals(key) || "labelSelector".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value))
                        labels.add(value);
                }
            }
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("f".equals(key) || "fieldSelector".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value))
                        fields.add(value);
                }
            }
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("o".equals(key) || "output".equals(key) || "outputTransformer".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value))
                        output.add(value);
                }
            }
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("w".equals(key) || "where".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value))
                        filters.add(value);
                }
            }
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("s".equals(key) || "sort".equals(key) || "sortBy".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value))
                        sorts.add(value);
                }
            }
        }
        return new ResourceSelectors(labels, fields, output, filters, sorts);
    }
}
