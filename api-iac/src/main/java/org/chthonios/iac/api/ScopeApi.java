package org.chthonios.iac.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.service.publication.PublishRequest;
import org.chthonios.iac.service.scope.ScopeTransport;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.lang.annotation.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAC_API_PATH;
import static org.chthonios.iac.service.scope.ScopeTransport.*;

/** Private inputs never enter the ordinary IAC message header or response map. */
@RestController
@RequestMapping(IAC_API_PATH)
@CrossOrigin
public class ScopeApi extends AbstractResourceApi implements WebMvcConfigurer, HandlerInterceptor {
    private final ScopeTransport transport;

    /** Creates the API over the shared scope transport. */
    public ScopeApi(ScopeTransport transport) { this.transport = transport; }

    /** Marks an endpoint that changes resources, naming the verb it performs. */
    @Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME)
    @interface Mutation { String value(); }

    @Override public void addInterceptors(InterceptorRegistry registry) { registry.addInterceptor(this); }

    private static void check(boolean ok) throws BadRequestException {
        if (!ok) throw new BadRequestException("InvalidRequest");
    }

    private static Map<String,String> selectors(HttpServletRequest request, boolean observation)
            throws BadRequestException {
        var metadata = new HashMap<String,String>();
        for (String key : Collections.list(request.getHeaderNames())) {
            var lower = key.toLowerCase(Locale.ROOT);
            check(!Set.of(CHTHONIOS_QUERY_LIMIT,CHTHONIOS_QUERY_OFFSET).contains(lower));
            if (!lower.startsWith("x-chth-iac-") && !PublishRequest.HEADERS.contains(lower)) continue;
            if (lower.equals(CORRELATION_ID)) continue;
            check(option(lower) || !observation && Set.of(IAC_DRY_RUN,"dryrun","drrun","ce-type","ce-verb").contains(lower));
            var values = Collections.list(request.getHeaders(key));
            check(values.size() == 1 && metadata.put(lower, values.getFirst()) == null);
        }
        for (var entry : request.getParameterMap().entrySet()) {
            check(entry.getValue().length == 1 && !entry.getKey().contains("["));
            check(!option(entry.getKey()) && !"cursor".equalsIgnoreCase(entry.getKey()));
            if (observation) check("apiVersion".equals(entry.getKey()));
        }
        if (request.getParameter("apiVersion") != null) metadata.put(IAC_API_VERSION,request.getParameter("apiVersion"));
        return options(metadata);
    }

    /** Observes a set of scopes and returns the basis that a later conditional change must present. */
    @PostMapping(value = "/kinds/ResourceScope/-/observe", consumes = "application/json", produces = "application/json")
    public Object observe(HttpServletRequest request, HttpServletResponse response, @RequestBody String body) throws Exception {
        return observe(request,response,body,null,null);
    }

    /** Lists one page of a scope's members under an observed basis. */
    @PostMapping(value = "/namespaces/{namespace}/ResourceScope/{name}/-/enumerate",
            consumes = "application/json", produces = "application/json")
    public Object enumerate(HttpServletRequest request, HttpServletResponse response, @RequestBody String body,
                            @PathVariable("namespace") String namespace, @PathVariable("name") String name) throws Exception {
        return observe(request,response,body,namespace,name);
    }

    private Object observe(HttpServletRequest request, HttpServletResponse response, String body,
                           String namespace, String name) throws Exception {
        var headers = selectors(request,true);
        headers.put(IAC_KIND,"ResourceScope");
        headers.put(IAC_VERB,name == null ? "observe" : "enumerate");
        if (name != null) {
            headers.put(IAC_NAMESPACE,namespace);
            headers.put(IAC_NAME,name);
        }
        return withRequestContext(response,getHeaders(request),() -> transport.read(headers,body));
    }

    // Spring has matched the exact IAC route and checked credentials. Consume conditional
    // requests before conversion so retries bind the original bytes and never dispatch twice.
    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        boolean read = handler instanceof HandlerMethod method && method.getBeanType() == ScopeApi.class;
        boolean supplied = request.getHeader(BASIS) != null || request.getHeader(ID) != null;
        // Private inputs in a URL must never fall through to an ordinary, unconditional operation.
        boolean misplaced = request.getQueryString() != null && request.getParameterMap().keySet().stream()
                .anyMatch(key -> option(key.split("\\[", 2)[0]));
        if (!supplied && !read && !misplaced) return true;
        response.setHeader("Cache-Control","no-store");
        if (read && !misplaced) return true;
        response.setContentType("application/json");
        try {
            check(!misplaced && handler instanceof HandlerMethod);
            var route = ((HandlerMethod) handler).getMethodAnnotation(Mutation.class);
            check(route != null);
            var result = conditional(request,response,route.value());
            response.getWriter().write(objectMapper.writeValueAsString(result));
        } catch (Exception problem) {
            var error = failure(problem);
            response.setStatus(error.status());
            response.getWriter().write(objectMapper.writeValueAsString(Map.of("error",error.code())));
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private Object conditional(HttpServletRequest request, HttpServletResponse response, String operation) throws Exception {
        var path = (Map<String,String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        var headers = selectors(request,false);
        String verb = path.getOrDefault("verb",operation);
        String api = headers.get(IAC_API_VERSION);
        String namespace = path.get("namespace"), kind = path.get("kind"), name = path.get("name");
        headers.put(IAC_VERB,verb);
        if (kind != null) {
            headers.put(IAC_NAMESPACE,namespace);
            headers.put(IAC_KIND,kind);
            headers.put(IAC_NAME,name);
        }
        boolean preview = PublishRequest.preview(headers) | PublishRequest.preview(request.getParameter("dryRun"))
                | PublishRequest.preview(request.getParameter("drRun"));
        String flag = headers.put(IAC_DRY_RUN,Boolean.toString(preview));
        var route = List.of(request.getMethod(),request.getRequestURI(),Objects.toString(request.getQueryString(),""),
                Objects.toString(request.getContentType(),""),Objects.toString(flag,""));
        var body = request.getInputStream().readAllBytes();
        String input = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
        if (Set.of("move","delete","transform").contains(operation)) check(body.length == 0);
        if (operation.equals("action")) check(!"insert-or-update".equals(verb));
        var caller = getHeaders(request);
        caller.put(IAC_DRY_RUN,Boolean.toString(preview));
        return withRequestContext(response, caller, () -> transport.use(headers,route,body,() -> {
            var selectors = getSelectors(request);
            String key = request.getParameter("key");
            switch (operation) {
                case "insert-or-update" -> resourceService.insertOrUpdate(unmarshallRequestContent(request,input),preview,selectors);
                case "delete" -> resourceService.delete(api,namespace,kind,name,preview,selectors);
                case "annotate" -> resourceService.annotate(api,namespace,kind,name,key,
                        unmarshallRequestContent(request,input),preview,selectors);
                case "label" -> resourceService.label(api,namespace,kind,name,key,
                        unmarshallRequestContent(request,input),preview,selectors);
                case "transform" -> resourceService.transform(api,namespace,kind,name,preview,selectors);
                case "move" -> resourceService.move(api,namespace,kind,name,path.getOrDefault("toNamespace",namespace),
                        path.get("toName"));
                case "action" -> {
                    var context = PublishRequest.VERB.equals(verb)
                            && PublishRequest.KIND.equals(resourceRegistry.getCanonicalKind(kind))
                            ? PublishRequest.read(headers,input,preview) : unmarshallRequestContent(request,input);
                    resourceService.execute(api,namespace,kind,name,verb,context,preview);
                }
                default -> throw new BadRequestException("InvalidRequest");
            }
            return null;
        }));
    }
}
