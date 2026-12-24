package org.chthonios.iac.api;

import org.chthonios.iac.model.core.ResourceList;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import org.chthonios.core.lang.MimeUtils;
import org.chthonios.core.lang.ResourceNotFoundException;
import org.chthonios.iac.model.core.Document;
import org.chthonios.iac.service.document.DocumentStore;
import org.chthonios.iac.service.document.DocumentWriter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.Parameters;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.NoSuchFileException;
import java.util.*;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.IAC_API_PATH;
import static org.chthonios.core.conf.Properties.IAC_DOCUMENT_SANDBOX;

/**
 * This API manages document resources, handling content encoding and rendering
 *
 * @since 1.0.0
 * */
@Tag(name = "IAC Service")
@ApiResponses({
        @ApiResponse(responseCode = "401", description = "The token is missing, invalid or expired",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
        @ApiResponse(responseCode = "403", description = "The token is for another service, or lacks the scope or role that this needs",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
@RestController()
@RequestMapping(IAC_API_PATH)
@CrossOrigin
public class DocumentsApi extends AbstractResourceApi {

    @Value(IAC_DOCUMENT_SANDBOX) private boolean sandbox;
    private DocumentStore documentStore;
    private DocumentWriter documentWriter;

    /**
     * Returns the document store backing this API.
     *
     * @return the {@link DocumentStore} instance
     */
    public DocumentStore getDocumentsService() {
        return documentStore;
    }

    /**
     * Injects the document store.
     *
     * @param documentStore the document store to set
     */
    @Autowired
    public void setDocumentsService(DocumentStore documentStore) {
        this.documentStore = documentStore;
    }

    /**
     * Injects the document writer.
     *
     * @param documentWriter the writer that stores uploads and replaces documents
     */
    @Autowired
    public void setDocumentWriter(DocumentWriter documentWriter) {
        this.documentWriter = documentWriter;
    }

    @PostMapping(value = {"/documents"}, produces = {"application/json", "text/plain"})
    @Operation(summary = "Uploads a document to a namespace named in the form or query, or to the default one",
            description = "Stores the file and creates or replaces the Document resource with the file's name",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "multipart/form-data")))
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The request is not a form, or the file is missing", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    })
    /**
     * Stores the uploaded document and creates a {@code Document} resource in the default namespace.
     *
     * @param request     the HTTP servlet request
     * @param response    the HTTP servlet response
     * @param document    the multipart file to upload
     * @param namespace   the target namespace (optional; uses request header if present)
     * @param encoding    the desired encoding for inline storage ({@code base64} or {@code UTF-8})
     * @param contentType the MIME content type of the document
     * @return the created document resource as JSON or plain text
     * @throws Exception if the upload or resource creation fails
     */
    public String handleDocumentUpload(HttpServletRequest request, HttpServletResponse response,
                                       @RequestParam("document") MultipartFile document,
                                       @Parameter(description = "The document's namespace") @RequestParam(name = "namespace", required = false) String namespace,
                                       @Parameter(description = "How to keep a file that is stored in the resource: base64 or UTF-8") @RequestParam(name = "encoding", required = false) String encoding,
                                       @Parameter(description = "The document's media type. Taken from the file when left out") @RequestParam(name = "content-type", required = false) String contentType
    ) throws Exception {
        return formatResponseContent(request, response, this.create(request, response, namespace, encoding, contentType, document));
    }

    @PostMapping(value = {"/documents/{namespace}"}, produces = {"application/json", "text/plain"})
    @Operation(summary = "Uploads a document to a namespace",
            description = "Stores the file and creates or replaces the Document resource with the file's name",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "multipart/form-data")))
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The request is not a form, or the file is missing", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    })
    /**
     * Stores the uploaded document and creates a {@code Document} resource in the specified namespace.
     *
     * @param request     the HTTP servlet request
     * @param response    the HTTP servlet response
     * @param document    the multipart file to upload
     * @param namespace   the target namespace path variable
     * @param encoding    the desired encoding for inline storage
     * @param contentType the MIME content type of the document
     * @return the created document resource as JSON or plain text
     * @throws Exception if the upload or resource creation fails
     */
    public String handleDocumentUploadAlt(HttpServletRequest request, HttpServletResponse response,
                                          @RequestParam("document") MultipartFile document,
                                          @Parameter(description = "The document's namespace") @PathVariable(name = "namespace") String namespace,
                                          @Parameter(description = "How to keep a file that is stored in the resource: base64 or UTF-8") @RequestParam(name = "encoding", required = false) String encoding,
                                          @Parameter(description = "The document's media type. Taken from the file when left out") @RequestParam(name = "content-type", required = false) String contentType
    ) throws Exception {
        return formatResponseContent(request, response, this.create(request, response, namespace, encoding, contentType, document));
    }

    @PostMapping(value = {"/documents/{namespace}/{kind}/{name}"}, produces = {"application/json", "text/plain"})
    @Operation(summary = "Uploads a document as a child of a resource",
            description = "Stores the file and creates or replaces the Document resource with the file's name",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "multipart/form-data")))
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = {@Content(mediaType = "application/json", schema = @Schema(implementation = ResourceList.class))}),
            @ApiResponse(responseCode = "400", description = "The request is not a form, or the file is missing", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    })
    /**
     * Stores the uploaded document, creates a {@code Document} resource, and links it as a child
     * of the specified parent resource.
     *
     * @param request     the HTTP servlet request
     * @param response    the HTTP servlet response
     * @param document    the multipart file to upload
     * @param namespace   the target namespace
     * @param kind        the parent resource kind
     * @param name        the parent resource name
     * @param encoding    the desired encoding for inline storage
     * @param contentType the MIME content type of the document
     * @return the created document resource as JSON or plain text
     * @throws Exception if the upload or resource creation fails
     */
    public String handleDocumentUploadParent(HttpServletRequest request, HttpServletResponse response,
                                          @RequestParam("document") MultipartFile document,
                                          @Parameter(description = "The document's namespace") @PathVariable(name = "namespace") String namespace,
                                          @Parameter(description = "The parent resource's kind") @PathVariable(name = "kind") String kind,
                                          @Parameter(description = "The parent resource's name") @PathVariable(name = "name") String name,
                                          @Parameter(description = "How to keep a file that is stored in the resource: base64 or UTF-8") @RequestParam(name = "encoding", required = false) String encoding,
                                          @Parameter(description = "The document's media type. Taken from the file when left out") @RequestParam(name = "content-type", required = false) String contentType
    ) throws Exception {
        return formatResponseContent(request, response, this.create(request, response, namespace, kind, name, "parent", encoding, contentType, document));
    }

    @GetMapping(value = {"/documents/{namespace}/{name}"}, produces = {"*/*"})
    @Operation(summary = "Gets a document's file",
            description = "Returns the file. The Document resource itself is under /namespaces")
    @Parameters({
            @Parameter(name = "namespace", description = "The namespace of the document (default for none)", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my-ns")),
            @Parameter(name = "name", description = "The name of the document", in = ParameterIn.PATH, schema = @Schema(type = "string", example = "my.pdf")),
    })
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "The file, with its own content type", content = @Content(mediaType = "*/*", schema = @Schema(type = "string", format = "binary"))),
            @ApiResponse(responseCode = "404", description = "There is no such resource", content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
    })

    /**
     * Retrieves a document resource and streams its content as an HTTP response.
     *
     * @param request   the HTTP servlet request
     * @param response  the HTTP servlet response
     * @param namespace the document namespace
     * @param name      the document name (filename)
     * @param download  if non-null, sets the Content-Disposition header to attachment mode
     * @return a {@link ResponseEntity} streaming the document content; if the content was just replaced, the
     *         resource is read again and its content type, name and size are used
     * @throws ResourceNotFoundException if the document's content is not in its store, even after reading the resource again
     * @throws Exception                 if the document cannot be found or streamed
     */
    public ResponseEntity<InputStreamResource> getDocument(HttpServletRequest request, HttpServletResponse response,
                                              @Parameter(description = "The document's namespace") @PathVariable(name = "namespace") String namespace,
                                              @Parameter(description = "The document's name") @PathVariable(name = "name") String name,
                                              @Parameter(description = "Any value asks the browser to save the file rather than show it") @RequestParam(name = "download", required = false) String download
    ) throws Exception {
        try {
            return formatResponseDocumentContent(request, response, this.getResource(request, response, "iac.chthonios.org/v1", namespace, "document", name), download);
        } catch (NoSuchFileException e) {
            // An upload may have replaced the content after the resource was read, and the replaced content is
            // deleted after a delay. The resource now points to the new content, so read it again, once.
            try {
                return formatResponseDocumentContent(request, response, this.getResource(request, response, "iac.chthonios.org/v1", namespace, "document", name), download);
            } catch (NoSuchFileException again) {
                var notFound = new ResourceNotFoundException(String.format("The content of document %s/%s was not found", namespace, name));
                notFound.initCause(again);
                throw notFound;
            }
        }
    }

    /**
     * Uploads a file to the backing store and creates the associated document resource without a parent.
     *
     * @param request     the HTTP servlet request
     * @param response    the HTTP servlet response
     * @param namespace   the target namespace
     * @param encoding    the desired encoding
     * @param contentType the MIME content type
     * @param file        the file to upload
     * @return the created document resource
     * @throws Exception if the upload or resource creation fails
     */
    protected Object create(HttpServletRequest request, HttpServletResponse response, String namespace, String encoding, String contentType, MultipartFile file) throws Exception {
        return create(request,response,namespace, null, null, null,  encoding,  contentType,  file);
    }

    /**
     * Uploads a file to the backing store and creates the associated document resource, optionally
     * linking it to a parent resource.
     *
     * @param request      the HTTP servlet request
     * @param response     the HTTP servlet response
     * @param namespace    the target namespace
     * @param kind         the parent resource kind (may be {@code null})
     * @param name         the parent resource name (may be {@code null})
     * @param relationship the relationship annotation to apply (e.g. {@code parent})
     * @param encoding     the desired encoding
     * @param contentType  the MIME content type
     * @param file         the file to upload
     * @return the created document resource
     * @throws Exception if the upload or resource creation fails
     */
    protected Object create(HttpServletRequest request, HttpServletResponse response, String namespace, String kind, String name, String relationship, String encoding, String contentType, MultipartFile file) throws Exception {
        var ns = request.getHeader(IAC_NAMESPACE) != null ? request.getHeader(IAC_NAMESPACE) : namespace;
        var enc = request.getHeader(ENCODING) != null ? request.getHeader(ENCODING) : encoding;
        var ct = request.getHeader(CONTENT_TYPE) != null ? request.getHeader(CONTENT_TYPE) : contentType;
        // Then the multipart part's own Content-Type, unless it's missing or the generic octet-stream.
        if (ct == null && file.getContentType() != null && !file.getContentType().isBlank()
                && !file.getContentType().equalsIgnoreCase("application/octet-stream")) {
            ct = file.getContentType();
        }
        ct = ct != null ? ct : MimeUtils.getMimeType(file.getOriginalFilename());

        return documentWriter.write(file, ns, ct, enc, document ->
                insertOrUpdateResources(request, response, namespace, kind, name, relationship, document, false));
    }

    /**
     * Formats a document resource response by resolving the document's MIME type,
     * setting response headers, and streaming the content.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param content  the document resource (as a raw map from the service response)
     * @param download if non-null, adds a Content-Disposition attachment header
     * @return a {@link ResponseEntity} with the document stream and appropriate headers
     * @throws Exception if document retrieval or header construction fails
     */
    protected ResponseEntity<InputStreamResource> formatResponseDocumentContent(HttpServletRequest request, HttpServletResponse response, Object content, String download) throws Exception {
        var resource = (Document) content;
        var metadata = resource.getMetadata();
        var spec = resource.getSpec();
        var contentType = spec.getContentType();
        var size =  spec.getSize();
        var down = request.getHeader(IAC_DOCUMENT_DOWNLOAD) != null ? request.getHeader(IAC_DOCUMENT_DOWNLOAD) : download;

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType(contentType.split("/")[0], contentType.split("/")[1]));
        // A document created through YAML may not give its size, and a length of 0 would cut off its content.
        if (size > 0) {
            headers.setContentLength(size);
        }

        if (down != null) {
            ContentDisposition contentDisposition = ContentDisposition.builder("attachment")
                    .filename(metadata.getName().toString())
                    .build();
            headers.setContentDisposition(contentDisposition);
        }

        if (sandbox) {
            headers.set("Content-Security-Policy", "sandbox");
            headers.set("X-Content-Type-Options", "nosniff");
        }

        return new ResponseEntity<>(new InputStreamResource(documentStore.get(content)), headers, HttpStatus.OK);
    }}
