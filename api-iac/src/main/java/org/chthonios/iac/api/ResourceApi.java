package org.chthonios.iac.api;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.ResourceSchemaSpec;
import org.chthonios.iac.service.publication.PublicationReceipt;
import org.chthonios.iac.model.core.Resource;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static org.chthonios.core.conf.Properties.IAC_API_PATH;

/**
 * Spring MVC REST controller for the primary IAC resource API.
 *
 * <p>Exposes the top-level resource operations (insert or update, annotate, label, transform, get, list,
 * delete, execute) under {@code /resources} and the namespace paths.
 * Delegates to the {@link org.chthonios.iac.service.ResourceService} directly.</p>
 *
 * @since 1.0.0
 */
@OpenAPIDefinition(info = @Info(title = "Chthonios"))
@Tag(name = "IAC Service", description = "This service is the Integration as Code (IAC) service — a declarative, Kubernetes-inspired\n" +
        "control plane for the bus. Camel routes, Drools rule sets, JSON schemas, templates, notifications, RBAC and custom\n" +
        "resource definitions are applied as YAML and reconciled at runtime.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@RestController()
@RequestMapping(IAC_API_PATH)
@CrossOrigin
public class ResourceApi extends AbstractResourceApi {

    // =========
    // Operations for resource upsert, get, delete, execute (verb), revisions
    // =========

    /** Creates or updates the resources in the request body. */
    @PostMapping(value = "/resources", consumes = {"application/json", "application/yaml"}, produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Insert or update resources",
            description = "Insert or update one or more resources")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "Resource(s) to provision", content = @Content(schema = @Schema(implementation = Resource.class)))
    @ScopeApi.Mutation("insert-or-update")
    public Object insertOrUpdateMapping(HttpServletRequest request, HttpServletResponse response, @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun, @RequestBody String resourceInput) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        Object result = insertOrUpdateResources(request, response, null, null, null, null, input, dryRun);
        return formatResponseContent(request, response, result);
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets a resource by namespace, kind and name",
            description = "Gets a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object getResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                 @PathVariable(name = "namespace") String namespace,
                                 @PathVariable(name = "kind") String kind,
                                 @PathVariable(name = "name") String name,
                                 @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.getResource(request, response, apiVersion, namespace, kind, name));
    }


    @DeleteMapping(value = "/namespaces/{namespace}/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Deletes a resource by namespace, kind and name",
            description = "Deletes a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @ScopeApi.Mutation("delete")
    public Object deleteResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                       @PathVariable(name = "namespace") String namespace,
                                       @PathVariable(name = "kind") String kind,
                                       @PathVariable(name = "name") String name,
                                       @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        if (previewRequested(request)) throw new BadRequestException("Unsupported delete preview");
        return formatResponseContent(request, response, this.deleteResource(request, response, apiVersion, namespace, kind, name));
    }

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/{verb}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Sends a request to execute an action on the IAC resource with the context provided.",
            description = "Sends a request to execute an action on the IAC resource with the context provided.")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "202", description = "Publication accepted for local delivery",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = PublicationReceipt.class))),
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "IAC resource context to execute", content = @Content(schema = @Schema(implementation = Object.class)))
    @ScopeApi.Mutation("action")
    public Object executeResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                      @PathVariable(name = "namespace") String namespace,
                                      @PathVariable(name = "kind") String kind,
                                      @PathVariable(name = "name") String name,
                                      @PathVariable(name = "verb") String verb,
                                      @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                      @RequestParam(required = false, name = "drRun") boolean dryRun,
                                      @RequestBody String resourceInput
    ) throws Exception {
        return formatResponseContent(request, response,
                executeResource(request, response, apiVersion, namespace, kind, name, verb, resourceInput, dryRun));
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/revisions", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets resource revisions by namespace, kind and name",
            description = "Gets a resource revisions by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listResourceLogsMapping(HttpServletRequest request, HttpServletResponse response,
                                     @PathVariable(name = "namespace") String namespace,
                                     @PathVariable(name = "kind") String kind,
                                     @PathVariable(name = "name") String name,
                                     @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                     @RequestParam(required = false, name = "start") String start,
                                     @RequestParam(required = false, name = "end") String end,
                                     @RequestParam(required = false, name = "from") String from,
                                     @RequestParam(required = false, name = "to") String to,
                                     @RequestParam(required = false, name = "offset") String offset,
                                     @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listResourceLogs(request, response, apiVersion, namespace, kind, name,start, end, from, to, offset, limit));
    }

    // =========
    // Transactional mutations for a resource
    // =========

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/annotations", consumes = {"application/json", "application/yaml"}, produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Annotates a resource by namespace, kind and name",
            description = "Annotates a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "IAC resource annotation(s) to add", content = @Content(schema = @Schema(implementation = Resource.class)))
    @ScopeApi.Mutation("annotate")
    public Object annotateResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                       @PathVariable(name = "namespace") String namespace,
                                       @PathVariable(name = "kind") String kind,
                                       @PathVariable(name = "name") String name,
                                       @RequestParam(required = false,name = "key") String key,
                                       @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                       @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun,
                                       @RequestBody String resourceInput
    ) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        return formatResponseContent(request, response, this.annotateResource(request, response, apiVersion, namespace, kind, name, key, input, dryRun));
    }

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/labels", consumes = {"application/json", "application/yaml"},  produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Labels a resource by namespace, kind and name",
            description = "Labels a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "IAC resource label(s) to add", content = @Content(schema = @Schema(implementation = Resource.class)))
    @ScopeApi.Mutation("label")
    public Object labelResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                    @PathVariable(name = "namespace") String namespace,
                                    @PathVariable(name = "kind") String kind,
                                    @PathVariable(name = "name") String name,
                                    @RequestParam(required = false, name = "key") String key,
                                    @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                    @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun,
                                    @RequestBody String resourceInput
    ) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        return formatResponseContent(request, response, this.labelResource(request, response, apiVersion, namespace, kind, name, key, input, dryRun));
    }

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/transform", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Transforms a resource by namespace, kind and name",
            description = "Transforms a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @ScopeApi.Mutation("transform")
    public Object transformResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                        @PathVariable(name = "namespace") String namespace,
                                        @PathVariable(name = "kind") String kind,
                                        @PathVariable(name = "name") String name,
                                        @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                        @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun
    ) throws Exception {
        return formatResponseContent(request, response, this.transformResource(request, response, apiVersion, namespace, kind, name, dryRun));
    }

    // =========
    // Operations for child | parent resource upserts, list
    // =========

    /** Creates or updates the resources in the request body as children of the resource in the path. */
    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/resources", consumes = {"application/json", "application/yaml"}, produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Insert or update child resources",
            description = "Insert or update one or more child resources")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "Resource(s) to provision", content = @Content(schema = @Schema(implementation = Resource.class)))
    public Object insertOrUpdateSubresourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                @PathVariable(name = "namespace") String namespace,
                                @PathVariable(name = "kind") String kind,
                                @PathVariable(name = "name") String name,
                                @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun, @RequestBody String resourceInput) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        Object result = insertOrUpdateResources(request, response, namespace, kind, name, "parent", input, dryRun);
        return formatResponseContent(request, response, result);
    }


    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/{subkind}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists a resources' sub-resources by kind",
            description = "Lists a resources' sub-resources by kind")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listSubResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                  @PathVariable(name = "namespace") String namespace,
                                  @PathVariable(name = "kind") String kind,
                                  @PathVariable(name = "name") String name,
                                  @PathVariable(name = "subkind") String subkind,
                                  @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                  @RequestParam(required = false, name = "offset") String offset,
                                  @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listSubResources(request, response, apiVersion, namespace, name, kind, subkind, offset, limit));
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/parent", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists parent resource for a given resources",
            description = "Lists parent resource for a given resources")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listParentResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                        @PathVariable(name = "namespace") String namespace,
                                        @PathVariable(name = "kind") String kind,
                                        @PathVariable(name = "name") String name,
                                        @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.listParentResource(request, response, apiVersion, namespace, name, kind));
    }

    // =========
    // Operations for moving a resource
    // =========

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/to/{toName}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Moves a resource by namespace, kind and name",
            description = "Moves a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @ScopeApi.Mutation("move")
    public Object moveResourceToName(HttpServletRequest request, HttpServletResponse response,
                                   @PathVariable(name = "namespace") String namespace,
                                   @PathVariable(name = "kind") String kind,
                                   @PathVariable(name = "name") String name,
                                   @PathVariable(name = "toName") String toName,
                                   @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        if (previewRequested(request)) throw new BadRequestException("Unsupported move preview");
        return formatResponseContent(request, response, this.moveResource(request, response, apiVersion, namespace, kind, name, namespace, toName));
    }

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/to/{toNamespace}/{toName}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Moves a resource by namespace, kind and name",
            description = "Moves a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    @ScopeApi.Mutation("move")
    public Object moveResourceToNamespace(HttpServletRequest request, HttpServletResponse response,
                                      @PathVariable(name = "namespace") String namespace,
                                      @PathVariable(name = "kind") String kind,
                                      @PathVariable(name = "name") String name,
                                      @PathVariable(name = "toNamespace") String toNamespace,
                                      @PathVariable(name = "toName") String toName,
                                      @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        if (previewRequested(request)) throw new BadRequestException("Unsupported move preview");
        return formatResponseContent(request, response, this.moveResource(request, response, apiVersion, namespace, kind, name, toNamespace,toName));
    }

    // =========
    // Operations for resource collections: listing and deleting
    // =========

    @GetMapping(value = "/namespaces/{namespace}/{kind}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists namespaced resources by kind",
            description = "Lists namespaced resources by kind")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                  @PathVariable(name = "namespace") String namespace,
                                  @PathVariable(name = "kind") String kind,
                                  @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                  @RequestParam(required = false, name = "offset") String offset,
                                  @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listResources(request, response, apiVersion, namespace, kind, offset, limit));
    }

    @GetMapping(value = "/namespaces/{namespace}/-/resources", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists all resources within the namespace provided",
            description = "Lists all resources within the namespace provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listNamespaceResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                            @PathVariable(name = "namespace") String namespace,
                                            @RequestParam(required = false, name = "offset") String offset,
                                            @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listNamespaceResources(request, response, namespace, offset, limit));
    }

    @GetMapping(value = "/kinds/{kind}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists kindred resources across all namespaces",
            description = "Lists kindred resources across all namespaces")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listKindredResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                          @PathVariable(name = "kind") String kind,
                                          @RequestParam(required = false, name = "offset") String offset,
                                          @RequestParam(required = false, name = "limit") String limit,
                                          @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.listKindredResources(request, response, apiVersion, kind, offset, limit));
    }

    @GetMapping(value = "/kinds/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists kindred resources across all namespaces with the name provided",
            description = "Lists kindred resources across all namespaces with the name provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object listKindredResourcesWithNameMapping(HttpServletRequest request, HttpServletResponse response,
                                          @PathVariable(name = "kind") String kind,
                                          @PathVariable(name = "name") String name,
                                          @RequestParam(required = false, name = "offset") String offset,
                                          @RequestParam(required = false, name = "limit") String limit,
                                          @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.listKindredResourcesWithName(request, response, apiVersion, kind, name, offset, limit));
    }

    @DeleteMapping(value = "/namespaces/{namespace}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Delete the namespace provided",
            description = "Delete the namespace provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object getDeleteNamespaceResources(HttpServletRequest request, HttpServletResponse response,
                                              @PathVariable(name = "namespace") String namespace,
                                              @RequestParam(required = false, name = "offset") String offset,
                                              @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.deleteNamespaceResources(request, response, namespace, offset, limit));
    }

    @DeleteMapping(value = "/namespaces/{namespace}/{kind}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Delete the namespace provided resources provided (using label selectors)",
            description = "Delete the namespace provided resources provided (using label selectors)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object deleteResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                         @PathVariable(name = "namespace") String namespace,
                                         @PathVariable(name = "kind") String kind,
                                         @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                         @RequestParam(required = false, name = "offset") String offset,
                                         @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.deleteResources(request, response, apiVersion, namespace, kind, offset, limit));
    }

    // =========
    // Operation for exposing JSON schemas from ResourcerSchemas
    // =========

    @GetMapping(value = "/json-schemas/{name}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets a JSON schema by name (from a resource schema)",
            description = "Gets a JSON schema by name (from a resource schema)")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
    })
    @Parameters({
            @Parameter(name = "Authorization", description = "Bearer authentication header", in = ParameterIn.HEADER, schema = @Schema(type = "string")),
    })
    public Object getJsonSchema(HttpServletRequest request, HttpServletResponse response,
                                @PathVariable(name = "name") String name,
                                @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        var resource = (Resource) this.getResource(request, response, apiVersion, "", "ResourceSchema", name);
        var spec = (ResourceSchemaSpec) resource.getSpec();
        var schema = (Map<String, Object>) spec.getSchema();
        var server = request.getRequestURL().toString().replace(request.getRequestURI(), "");
        if (!spec.getType().toString().equalsIgnoreCase("https://json-schema.org/draft/2020-12/schema"))
            throw new BadRequestException(String.format("Schema %s is not a https://json-schema.org/draft/2020-12/schema type schema", name));
        return formatResponseContent(request, response, schema).replace("https://iac.chthonios.org", server);
    }

}
