package org.chthonios.iac.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.RemoteExchange;
import org.chthonios.iac.model.core.ResourceListExpansion;
import org.chthonios.iac.model.core.ResourceSelectors;
import org.chthonios.iac.service.ResourceRegistry;
import org.chthonios.iac.service.scope.ScopeTransport;
import org.chthonios.iac.service.ResourceService;
import org.chthonios.iac.service.publication.PublicationReceipt;
import org.chthonios.iac.service.publication.PublishRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.AUDIENCE_IAC;
import static org.chthonios.core.conf.Properties.DATABASE_QUERY_LIMIT_DEFAULT;
import static org.chthonios.core.conf.Properties.IAC_BASIC_AUTH;

/**
 * Abstract base class for IAC REST API controllers.
 *
 * <p>Extends the core {@link org.chthonios.core.api.AbstractApi} with IAC-specific
 * helpers for dispatching resource operations (insert or update, get, list, annotate, label, transform,
 * delete, execute) to the {@link ResourceService}.
 * Handles request header extraction, selector building, and HTTP response content-type
 * negotiation.</p>
 *
 * @since 1.0.0
 */
@Component
public class AbstractResourceApi extends AbstractApi {

    @Autowired
    private BrowserNavigation navigation;

    @Autowired
    private RequestExpressions requestExpressions;

    // Both resource and document reads share this single decision point, before any Basic challenge.
    @Override
    protected String getExceptionResponse(HttpServletRequest request, HttpServletResponse response,
                                          Exception failure) throws Exception {
        var result = ScopeTransport.failure(failure);
        if (this instanceof ScopeApi || result.status() == 409) {
            response.setHeader("Cache-Control","no-store");
            response.setStatus(result.status());
            response.setContentType("application/json");
            return objectMapper.writeValueAsString(Map.of("error",result.code()));
        }
        return navigation.onDenial(request, response, failure) ? null : super.getExceptionResponse(request, response, failure);
    }

    @Override protected Map<String,String> readMessageHeaders(HttpServletRequest request) {
        var headers = super.readMessageHeaders(request);
        headers.keySet().removeIf(ScopeTransport::option);
        return headers;
    }

    @Autowired
    protected ResourceService resourceService;

    @Autowired
    protected ResourceRegistry resourceRegistry;

    @Value(DATABASE_QUERY_LIMIT_DEFAULT)
    private int defaultQueryLimit;

    @Value(IAC_BASIC_AUTH)
    private boolean basicAuth;

    /** Offer a Basic challenge only when the IAC chain accepts Basic credentials. */
    @Override
    protected boolean offersBasic() {
        return basicAuth;
    }

    @Value(AUDIENCE_IAC)
    private String audience;

    /** {@inheritDoc} */
    protected String getAudience() {
        return audience;
    }

    /**
     * Inserts or updates the supplied resources, optionally relating them to an owning resource.
     *
     * <p>The owning resource comes only from the arguments. Unlike the other operations, resource
     * headers on the request do not override it.</p>
     *
     * @param request incoming HTTP request
     * @param response response to receive the operation headers
     * @param namespace namespace of the owning resource, or null
     * @param kind kind of the owning resource, or null
     * @param name name of the owning resource, or null
     * @param relationship relationship to the owning resource (such as {@code parent}), or null
     * @param input resource or resources to insert or update
     * @param dryRun whether to validate without persisting
     * @return the resulting resources, after any requested output transformation
     * @throws Exception if authorisation or the operation fails
     */
    protected Object insertOrUpdateResources(HttpServletRequest request, HttpServletResponse response, String namespace, String kind, String name, String relationship, Object input, boolean dryRun) throws Exception {
        return withRequestContext(
                response,
                getOperationHeaders(request, dryRun),
                () -> resourceService.insertOrUpdate(
                        null, namespace, kind, name, relationship,
                        input, dryRun, getSelectors(request)
                ));
    }

    protected Object getResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.get(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        getSelectors(request)));
    }

    protected Object annotateResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String key, Object input, boolean dryRun) throws Exception {
        return withRequestContext(
                response,
                getOperationHeaders(request, dryRun),
                () -> resourceService.annotate(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        headerOrDefault(request, IAC_ANNOTATION_KEY, key),
                        input, dryRun, getSelectors(request)
                ));
    }

    protected Object labelResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String key, Object input, boolean dryRun) throws Exception {
        return withRequestContext(
                response,
                getOperationHeaders(request, dryRun),
                () -> resourceService.label(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        headerOrDefault(request, IAC_LABEL_KEY, key),
                        input, dryRun, getSelectors(request)
                ));
    }

    protected Object transformResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, boolean dryRun) throws Exception {
        return withRequestContext(
                response,
                getOperationHeaders(request, dryRun),
                () -> resourceService.transform(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        dryRun,
                        getSelectors(request)
                ));
    }

    protected Object moveResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String toNamespace, String toName) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.move(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        headerOrDefault(request, IAC_TO_NAMESPACE, toNamespace),
                        headerOrDefault(request, IAC_TO_NAME, toName)
                ));
    }

    private ResourceSelectors getListSelectors(HttpServletRequest request, boolean supportsExpansion) throws BadRequestException {
        var selectors = getSelectors(request);
        if (request.getParameter("expand") != null) {
            if (!selectors.getLabelSelectors().isEmpty()) {
                throw new BadRequestException("labelSelector cannot be combined with expand. Use an indexed where filter to select seeds.");
            }
            if (!selectors.getFieldSelectors().isEmpty()) {
                throw new BadRequestException("fieldSelector cannot be combined with expand. Use an indexed where filter to select seeds.");
            }
            if (!supportsExpansion) throw new BadRequestException("expand requires a list of a single kind.");
            if (request.getParameterValues("expand").length != 1) throw new BadRequestException("Supply one expand relation.");
            var depths = request.getParameterValues("depth");
            if (depths != null && depths.length != 1) throw new BadRequestException("Supply one depth.");
            try {
                var expansion = new ResourceListExpansion(request.getParameter("expand"), depths == null ? 1 : Integer.parseInt(depths[0]));
                expansion.validate();
                selectors.setExpansion(expansion);
            } catch (NumberFormatException e) {
                throw new BadRequestException("depth must be an integer between 0 and 3.");
            }
        } else if (request.getParameter("depth") != null) {
            throw new BadRequestException("depth requires expand.");
        }
        return selectors;
    }

    protected Object listResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.list(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        getListSelectors(request, true),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listSubResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String name, String kind, String subkind, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.listResourceChildren(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_SUB_KIND, subkind),
                        headerOrDefault(request, IAC_NAME, name),
                        getListSelectors(request, false),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listParentResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String name, String kind) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.getResourceParent(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        getSelectors(request)
                ));
    }


    protected Object deleteResource(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.delete(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        false, getSelectors(request)
                ));
    }

    private static String parameter(HttpServletRequest request, String name) throws BadRequestException {
        // Spring also binds name[] to a scalar @RequestParam. Never ignore an alternate selector or preview.
        if (request.getParameterMap().keySet().stream().anyMatch(key -> key.startsWith(name + "["))) {
            throw new BadRequestException("Expected a scalar publication parameter");
        }
        var values = request.getParameterValues(name);
        if (values == null) return null;
        if (values.length != 1) throw new BadRequestException("Ambiguous publication parameter");
        return values[0];
    }

    /** Returns whether a dry run was requested by query parameter or by any {@code x-chth-iac-dry-run} header. */
    protected static boolean previewRequested(HttpServletRequest request) throws BadRequestException {
        boolean requested = PublishRequest.preview(parameter(request, "dryRun"))
                | PublishRequest.preview(parameter(request, "drRun"));
        var values = request.getHeaders(IAC_DRY_RUN);
        while (values.hasMoreElements()) requested |= PublishRequest.preview(values.nextElement());
        return requested;
    }

    private Object publish(HttpServletRequest request, HttpServletResponse response,
                           String namespace, String kind, String name, String verb, String input) throws Exception {
        var selected = new HashMap<String, String>();
        for (var key : PublishRequest.HEADERS) {
            var values = request.getHeaders(key);
            if (values.hasMoreElements()) selected.put(key, values.nextElement());
            if (values.hasMoreElements()) throw new BadRequestException("Ambiguous publication header");
        }
        var headers = PublishRequest.metadata(selected);
        String api = PublishRequest.selector(parameter(request, "apiVersion"), headers.get(IAC_API_VERSION));
        PublishRequest.selector(namespace, headers.get(IAC_NAMESPACE));
        PublishRequest.selector(kind, headers.get(IAC_KIND));
        PublishRequest.selector(name, headers.get(IAC_NAME));
        PublishRequest.selector(verb, headers.get(IAC_VERB));
        if (!PublishRequest.API.equals(api) || !PublishRequest.VERB.equals(verb)) {
            throw new BadRequestException("Invalid publication operation");
        }
        // Evaluate all flags, including malformed flags alongside a valid preview.
        boolean preview = PublishRequest.preview(parameter(request, "dryRun"))
                | PublishRequest.preview(parameter(request, "drRun"))
                | PublishRequest.preview(headers);
        var context = PublishRequest.read(headers, input, preview);
        var result = withRequestContext(response, getOperationHeaders(request, preview),
                () -> resourceService.execute(api, namespace, kind, name, verb, context, preview));
        if (result instanceof PublicationReceipt) response.setStatus(HttpServletResponse.SC_ACCEPTED);
        return result;
    }

    /**
     * Runs a verb on a resource. Publishing to a CloudEvent destination takes its own path, because it reads
     * CloudEvent headers.
     */
    protected Object executeResource(HttpServletRequest request, HttpServletResponse response, String apiVersion,
                                     String namespace, String kind, String name, String verb, String input, boolean dryRun) throws Exception {
        if (PublishRequest.VERB.equalsIgnoreCase(verb) || PublishRequest.VERB.equalsIgnoreCase(request.getHeader(IAC_VERB))) {
            String override = request.getHeader(IAC_KIND);
            if (PublishRequest.KIND.equalsIgnoreCase(resourceRegistry.getCanonicalKind(kind))
                    || override != null && PublishRequest.KIND.equalsIgnoreCase(resourceRegistry.getCanonicalKind(override))) {
                return publish(request, response, namespace, kind, name, verb, input);
            }
        }
        Object context = unmarshallRequestContent(request, input);
        String targetKind = headerOrDefault(request, IAC_KIND, kind);
        String targetVerb = headerOrDefault(request, IAC_VERB, verb);
        String targetApi = headerOrDefault(request, IAC_API_VERSION, apiVersion);
        boolean effectiveDryRun = dryRun | previewRequested(request);
        return withRequestContext(response, getOperationHeaders(request, effectiveDryRun), () -> {
            Object result = resourceService.execute(
                    targetApi, headerOrDefault(request, IAC_NAMESPACE, namespace), targetKind,
                    headerOrDefault(request, IAC_NAME, name), targetVerb, context, effectiveDryRun);
            String contentType = ThreadLocalState.headers.get().get(CONTENT_TYPE);
            if (StringUtils.isNotEmpty(contentType)) {
                response.setHeader(CONTENT_TYPE, contentType);
                response.setContentType(contentType);
            }
            if (result instanceof RemoteExchange<?> exchange) {
                return withRequestContext(response, exchange).getBody();
            }
            if (result instanceof Map<?, ?> envelope && envelope.get("headers") instanceof Map<?, ?> exchangeHeaders
                    && envelope.get("body") != null) {
                var reply = new RemoteExchange<>(envelope.get("body"));
                exchangeHeaders.forEach((key, value) -> reply.getHeaders().put(key.toString(), String.valueOf(value)));
                return withRequestContext(response, reply).getBody();
            }
            return result;
        });
    }


    private void rejectExpansionOnDelete(HttpServletRequest request) throws BadRequestException {
        if (request.getParameter("expand") != null || request.getParameter("depth") != null) {
            throw new BadRequestException("Expansion parameters are supported only on list requests.");
        }
    }

    protected Object deleteResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String offset, String limit) throws Exception {
        rejectExpansionOnDelete(request);
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.deleteCollection(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        getSelectors(request), false,
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listNamespaceResources(HttpServletRequest request, HttpServletResponse response, String namespace, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.listNamespace(
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        getListSelectors(request, false),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listKindredResources(HttpServletRequest request, HttpServletResponse response, String kind, String offset, String limit) throws Exception {
        return listKindredResources(request, response, null, kind, offset, limit);
    }

    /** Lists resources of one kind across namespaces, using the selectors and page in the request. */
    protected Object listKindredResources(HttpServletRequest request, HttpServletResponse response, String apiVersion, String kind, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.listKindred(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_KIND, kind),
                        getListSelectors(request, true),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listKindredResourcesWithName(HttpServletRequest request, HttpServletResponse response, String kind, String name, String offset, String limit) throws Exception {
        return listKindredResourcesWithName(request, response, null, kind, name, offset, limit);
    }

    /** Lists resources of one kind and name across namespaces, using the selectors and page in the request. */
    protected Object listKindredResourcesWithName(HttpServletRequest request, HttpServletResponse response, String apiVersion, String kind, String name, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.listKindredResourcesWithName(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        getListSelectors(request, true),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object listResourceLogs(HttpServletRequest request, HttpServletResponse response, String apiVersion, String namespace, String kind, String name, String start, String end, String from, String to, String offset, String limit) throws Exception {
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.listResourceRevisions(
                        headerOrDefault(request, IAC_API_VERSION, apiVersion),
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        headerOrDefault(request, IAC_KIND, kind),
                        headerOrDefault(request, IAC_NAME, name),
                        getListSelectors(request, false),
                        headerOrDefault(request, IAC_REVISION_START, start),
                        headerOrDefault(request, IAC_REVISION_END, end),
                        headerOrDefault(request, IAC_TIMESTAMP_FROM, from),
                        headerOrDefault(request, IAC_TIMESTAMP_TO, to),
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    protected Object deleteNamespaceResources(HttpServletRequest request, HttpServletResponse response, String namespace, String offset, String limit) throws Exception {
        rejectExpansionOnDelete(request);
        return withRequestContext(
                response,
                getHeaders(request),
                () -> resourceService.deleteNamespace(
                        headerOrDefault(request, IAC_NAMESPACE, namespace),
                        false,
                        pageValue(request, CHTHONIOS_QUERY_OFFSET, offset, 0),
                        pageValue(request, CHTHONIOS_QUERY_LIMIT, limit, defaultQueryLimit)
                ));
    }

    /**
     * Reads a request header, using the fallback only when the header is absent.
     *
     * @param request incoming HTTP request
     * @param key header name
     * @param fallback value to use when absent
     * @return the selected value, which may be empty
     */
    private String headerOrDefault(HttpServletRequest request, String key, String fallback) {
        String value = request.getHeader(key);
        return value == null ? fallback : value;
    }

    /**
     * Resolves a pagination value from the header, then the request parameter, using the default when
     * the selected value is blank.
     *
     * @param request incoming HTTP request
     * @param key pagination header name
     * @param parameter pagination request parameter
     * @param fallback default offset or limit
     * @return the resolved offset or limit
     * @throws NumberFormatException if a nonblank value cannot be parsed as an integer
     */
    private int pageValue(HttpServletRequest request, String key, String parameter, int fallback) {
        String value = headerOrDefault(request, key, parameter);
        return StringUtils.isBlank(value) ? fallback : Integer.parseInt(value.trim());
    }

    /**
     * Collects the checked caller and resource-operation headers and records the effective
     * dry-run flag.
     *
     * @param request incoming HTTP request
     * @param dryRun whether the operation should run as a dry run
     * @return the message headers for the resource operation
     * @throws Exception if the request headers cannot be read
     */
    private Map<String, String> getOperationHeaders(HttpServletRequest request, boolean dryRun) throws Exception {
        var headers = getHeaders(request);
        headers.put(IAC_DRY_RUN, String.valueOf(dryRun | previewRequested(request)));
        return headers;
    }

    protected ResourceSelectors getSelectors(HttpServletRequest request) throws BadRequestException {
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
                    if (StringUtils.isNotEmpty(value)) {
                        requestExpressions.check(key, value);
                        fields.add(value);
                    }
                }
            }
            if (ObjectUtils.isNotEmpty(tuple.getValue()) && ("o".equals(key) || "output".equals(key) || "outputTransformer".equals(key))) {
                for (var value : tuple.getValue()) {
                    if (StringUtils.isNotEmpty(value)) {
                        requestExpressions.check(key, value);
                        output.add(value);
                    }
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

    /**
     * {@inheritDoc}
     *
     * <p>Also makes the IAC dry-run flag and IAM passphrase available to the operation on the current
     * thread.</p>
     */
    @Override
    protected <T> T withRequestContext(HttpServletResponse response, Map<String, String> headers,
                                       Callable<T> operation) throws Exception {

        ThreadLocalState.headers.get().put(IAM_PASSPHRASE, headers.get(IAM_PASSPHRASE));
        ThreadLocalState.headers.get().put(IAC_DRY_RUN, headers.get(IAC_DRY_RUN));

        ThreadLocalState.putCorrelationId(headers.get(CORRELATION_ID));

        return super.withRequestContext(response, headers, operation);
    }

}
