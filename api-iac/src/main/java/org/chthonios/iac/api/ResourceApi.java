package org.chthonios.iac.api;

import java.lang.annotation.Target;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Retention;
import java.lang.annotation.ElementType;
import org.chthonios.iac.model.core.ResourceList;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.ResourceSchemaSpec;
import org.chthonios.iac.service.publication.PublicationReceipt;
import org.chthonios.iac.model.core.Resource;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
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
@Tag(name = "IAC Service", description = "This service is the Integration as Code (IAC) service — a declarative, Kubernetes-inspired\n" +
        "control plane for the bus. Camel routes, Drools rule sets, JSON schemas, templates, notifications, RBAC and custom\n" +
        "resource definitions are applied as YAML and reconciled at runtime.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@ApiResponses({
        @ApiResponse(responseCode = "401", description = "The token is missing, invalid or expired",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
        @ApiResponse(responseCode = "403", description = "The token is for another service, or lacks the scope or role that this needs",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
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
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "One resource, or several as a list or as YAML documents", content = @Content(schema = @Schema(implementation = Resource.class)))
    @ScopeApi.Mutation("insert-or-update")
    public Object insertOrUpdateMapping(HttpServletRequest request, HttpServletResponse response, @Parameter(description = "Whether to validate and return the result without storing it") @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun, @RequestBody String resourceInput) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        Object result = insertOrUpdateResources(request, response, null, null, null, null, input, dryRun);
        return formatResponseContent(request, response, result);
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets a resource by namespace, kind and name",
            description = "Gets a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    public Object getResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                 @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                 @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                 @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                 @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.getResource(request, response, apiVersion, namespace, kind, name));
    }


    @DeleteMapping(value = "/namespaces/{namespace}/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Deletes a resource by namespace, kind and name",
            description = "Deletes a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @ScopeApi.Mutation("delete")
    public Object deleteResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                       @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                       @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                       @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                       @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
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
            @ApiResponse(responseCode = "200", description = "The action's result, or the resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "object"))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "IAC resource context to execute", content = @Content(schema = @Schema(implementation = Object.class)))
    @ScopeApi.Mutation("action")
    public Object executeResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                      @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                      @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                      @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                      @Parameter(description = "The action, as the kind defines it") @PathVariable(name = "verb") String verb,
                                      @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                      @Parameter(description = "Whether to validate without any effect. dryRun works too") @RequestParam(required = false, name = "drRun") boolean dryRun,
                                      @RequestBody String resourceInput
    ) throws Exception {
        return formatResponseContent(request, response,
                executeResource(request, response, apiVersion, namespace, kind, name, verb, resourceInput, dryRun));
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/revisions", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets resource revisions by namespace, kind and name",
            description = "Gets resource revisions by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Selectors
    public Object listResourceLogsMapping(HttpServletRequest request, HttpServletResponse response,
                                     @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                     @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                     @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                     @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                     @Parameter(description = "The first revision number to return") @RequestParam(required = false, name = "start") String start,
                                     @Parameter(description = "The last revision number to return") @RequestParam(required = false, name = "end") String end,
                                     @Parameter(description = "The earliest time to return, in epoch milliseconds") @RequestParam(required = false, name = "from") String from,
                                     @Parameter(description = "The latest time to return, in epoch milliseconds") @RequestParam(required = false, name = "to") String to,
                                     @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                     @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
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
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "The annotations to add, as a map. With the key parameter, one value", content = @Content(schema = @Schema(type = "object", example = "{\"team\":\"ledger\"}")))
    @ScopeApi.Mutation("annotate")
    public Object annotateResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                       @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                       @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                       @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                       @Parameter(description = "The one key to set to the body's value. Every entry of the body when left out") @RequestParam(required = false,name = "key") String key,
                                       @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                       @Parameter(description = "Whether to validate and return the result without storing it") @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun,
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
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "The labels to add, as a map. With the key parameter, one value", content = @Content(schema = @Schema(type = "object", example = "{\"team\":\"ledger\"}")))
    @ScopeApi.Mutation("label")
    public Object labelResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                    @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                    @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                    @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                    @Parameter(description = "The one key to set to the body's value. Every entry of the body when left out") @RequestParam(required = false, name = "key") String key,
                                    @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                    @Parameter(description = "Whether to validate and return the result without storing it") @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun,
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
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @ScopeApi.Mutation("transform")
    public Object transformResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                        @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                        @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                        @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                        @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                        @Parameter(description = "Whether to validate and return the result without storing it") @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun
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
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @io.swagger.v3.oas.annotations.parameters.RequestBody(description = "One resource, or several as a list or as YAML documents", content = @Content(schema = @Schema(implementation = Resource.class)))
    public Object insertOrUpdateSubresourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                @Parameter(description = "Whether to validate and return the result without storing it") @RequestParam(name = "dryRun", defaultValue = "false") boolean dryRun, @RequestBody String resourceInput) throws Exception {
        Object input = unmarshallRequestContent(request, resourceInput);
        Object result = insertOrUpdateResources(request, response, namespace, kind, name, "parent", input, dryRun);
        return formatResponseContent(request, response, result);
    }


    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/{subkind}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists a resource's children of a kind",
            description = "Lists a resource's children of a kind")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Selectors
    public Object listSubResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                  @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                  @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                  @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                  @Parameter(description = "The kind of child to list") @PathVariable(name = "subkind") String subkind,
                                  @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                  @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                  @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listSubResources(request, response, apiVersion, namespace, name, kind, subkind, offset, limit));
    }

    @GetMapping(value = "/namespaces/{namespace}/{kind}/{name}/-/parent", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Gets a resource's parent",
            description = "Gets a resource's parent")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    public Object listParentResourceMapping(HttpServletRequest request, HttpServletResponse response,
                                        @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                        @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                        @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                        @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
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
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @ScopeApi.Mutation("move")
    public Object moveResourceToName(HttpServletRequest request, HttpServletResponse response,
                                   @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                   @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                   @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                   @Parameter(description = "The new name") @PathVariable(name = "toName") String toName,
                                   @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        if (previewRequested(request)) throw new BadRequestException("Unsupported move preview");
        return formatResponseContent(request, response, this.moveResource(request, response, apiVersion, namespace, kind, name, namespace, toName));
    }

    @PostMapping(value = "/namespaces/{namespace}/{kind}/{name}/to/{toNamespace}/{toName}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Moves a resource by namespace, kind and name",
            description = "Moves a resource by namespace, kind and name")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = Resource.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @ScopeApi.Mutation("move")
    public Object moveResourceToNamespace(HttpServletRequest request, HttpServletResponse response,
                                      @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                      @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                      @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                      @Parameter(description = "The new namespace") @PathVariable(name = "toNamespace") String toNamespace,
                                      @Parameter(description = "The new name") @PathVariable(name = "toName") String toName,
                                      @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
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
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
    })
    @Selectors
    public Object listResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                  @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                  @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                  @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                  @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                  @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listResources(request, response, apiVersion, namespace, kind, offset, limit));
    }

    @GetMapping(value = "/namespaces/{namespace}/-/resources", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists all resources within the namespace provided",
            description = "Lists all resources within the namespace provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Selectors
    public Object listNamespaceResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                            @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                            @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                            @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.listNamespaceResources(request, response, namespace, offset, limit));
    }

    @GetMapping(value = "/kinds/{kind}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists kindred resources across all namespaces",
            description = "Lists kindred resources across all namespaces")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
    })
    @Selectors
    public Object listKindredResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                          @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                          @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                          @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit,
                                          @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.listKindredResources(request, response, apiVersion, kind, offset, limit));
    }

    @GetMapping(value = "/kinds/{kind}/{name}", produces = {"application/json", "application/yaml", "text/plain", "text/html"})
    @Operation(summary = "Lists kindred resources across all namespaces with the name provided",
            description = "Lists kindred resources across all namespaces with the name provided")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Parameters({
            @Parameter(name = "expand", in = ParameterIn.QUERY, description = "Named same-kind relationship in the index policy. Use where to select seeds."),
            @Parameter(name = "depth", in = ParameterIn.QUERY, description = "Relationship steps from the seed list.",
                    schema = @Schema(type = "integer", minimum = "0", maximum = "3", defaultValue = "1")),
    })
    @Selectors
    public Object listKindredResourcesWithNameMapping(HttpServletRequest request, HttpServletResponse response,
                                          @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                          @Parameter(description = "The resource's name") @PathVariable(name = "name") String name,
                                          @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                          @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit,
                                          @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        return formatResponseContent(request, response, this.listKindredResourcesWithName(request, response, apiVersion, kind, name, offset, limit));
    }

    @DeleteMapping(value = "/namespaces/{namespace}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Deletes a namespace and the resources in it",
            description = "Deletes a namespace and the resources in it")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    public Object getDeleteNamespaceResources(HttpServletRequest request, HttpServletResponse response,
                                              @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                              @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                              @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
    ) throws Exception {
        return formatResponseContent(request, response, this.deleteNamespaceResources(request, response, namespace, offset, limit));
    }

    @DeleteMapping(value = "/namespaces/{namespace}/{kind}", produces = {"application/json", "application/yaml", "text/plain"})
    @Operation(summary = "Deletes the resources of a kind in a namespace that match the selectors",
            description = "Deletes the resources of a kind in a namespace that match the selectors")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    @Selectors
    public Object deleteResourcesMapping(HttpServletRequest request, HttpServletResponse response,
                                         @Parameter(description = "The resource's namespace") @PathVariable(name = "namespace") String namespace,
                                         @Parameter(description = "The kind, by its name, plural or short name") @PathVariable(name = "kind") String kind,
                                         @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion,
                                         @Parameter(description = "How many matches to skip") @RequestParam(required = false, name = "offset") String offset,
                                         @Parameter(description = "The most to return") @RequestParam(required = false, name = "limit") String limit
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
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(type = "object", description = "A draft 2020-12 JSON schema"))}),
            @ApiResponse(responseCode = "400", description = "The kind, selector, parameter or body is not supported", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })
    public Object getJsonSchema(HttpServletRequest request, HttpServletResponse response,
                                @Parameter(description = "The name of the ResourceSchema") @PathVariable(name = "name") String name,
                                @Parameter(description = "The kind's API version. The registered one when left out") @RequestParam(required = false, name = "apiVersion") String apiVersion
    ) throws Exception {
        var resource = (Resource) this.getResource(request, response, apiVersion, "", "ResourceSchema", name);
        var spec = (ResourceSchemaSpec) resource.getSpec();
        var schema = (Map<String, Object>) spec.getSchema();
        var server = request.getRequestURL().toString().replace(request.getRequestURI(), "");
        if (!spec.getType().toString().equalsIgnoreCase("https://json-schema.org/draft/2020-12/schema"))
            throw new BadRequestException(String.format("Schema %s is not a https://json-schema.org/draft/2020-12/schema type schema", name));
        return formatResponseContent(request, response, schema).replace("https://iac.chthonios.org", server);
    }

    /** The selectors of a request for several resources. Each may be repeated, and all of them must match. */
    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    @Parameters({
            @Parameter(name = "labelSelector", in = ParameterIn.QUERY, description = "Labels to match, such as team=ledger, team in (a,b) or !team. Also selector or l",
                    array = @ArraySchema(schema = @Schema(type = "string"))),
            @Parameter(name = "fieldSelector", in = ParameterIn.QUERY, description = "An expression over any field. Also f",
                    array = @ArraySchema(schema = @Schema(type = "string"))),
            @Parameter(name = "where", in = ParameterIn.QUERY, description = "An indexed column to match. Needs a ResourceIndexPolicy for the kind. Also w",
                    array = @ArraySchema(schema = @Schema(type = "string"))),
            @Parameter(name = "sort", in = ParameterIn.QUERY, description = "An indexed column to sort by. Also sortBy or s",
                    array = @ArraySchema(schema = @Schema(type = "string"))),
            @Parameter(name = "outputTransformer", in = ParameterIn.QUERY, description = "A transformer to pass the result through. Also output or o",
                    array = @ArraySchema(schema = @Schema(type = "string"))),
    })
    private @interface Selectors {
    }
}
