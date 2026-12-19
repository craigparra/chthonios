package org.chthonios.core.attachments;

import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.sdk.Attachments;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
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
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Base64;
import java.util.List;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * API for uploading attachments into the cache, for later addition to
 * an Apache Camel Exchange by the {@link org.chthonios.core.bus.AttachmentsProcessor}.
 *
 * @since 1.0.0
 */
@Tag(name = "Attachment Service", description = "Holds file attachments for a while so that a later request, such as a message, can refer to them.", externalDocs = @ExternalDocumentation ( description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
@SecurityRequirements
@RestController()
@RequestMapping(ATTACHMENTS_API_PATH)
@CrossOrigin
public class AttachmentsApi extends AbstractApi {

	@Value(AUDIENCE_ATTACHMENTS)
	private String audience;

	/** {@inheritDoc} */
	@Override
	protected String getAudience() {
		return audience;
	}

	@Autowired	Attachments attachments;

    @PostMapping(value = ATTACHMENTS_API_OPERATION_PATH, produces = {"application/json","text/plain"})
    @Operation(summary = "Add a file attachment",
            requestBody = @RequestBody(required = true, content = @Content(mediaType = "multipart/form-data")),
            description= "Uploads and caches a file attachment for later processing")
	@Parameters({
			@Parameter(name = "id", description = "The unique id to use for the attachment(s)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="uuid")),
			@Parameter(name = "ttl", description = "The time-to-live of the cache value (in seconds)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3600")),
			@Parameter(name = "idle", description = "The max idle of the cache value (in seconds)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="3600")),
	  	    @Parameter(name = ATTACHMENTS_ID, description = "The unique id for the attachment(s)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="uuid")),
	  	    @Parameter(name = CACHE_TTL, description = "The time-to-live of the cache value (in seconds)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="3600")),
			@Parameter(name = CACHE_IDLE, description = "The max idle of the cache value (in seconds)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="3600")),
	})

    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "attachment.txt")) }),
            @ApiResponse(responseCode = "400", description = "The request is not a form, or the file is missing", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
    } )

    /**
     * Handles a multipart file upload, encodes the file as Base64, and stores it in the cache.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param file     the multipart file to upload
     * @param id       optional attachment identifier (overridden by the {@code x-chth-attachments-id} header if present)
     * @param ttl      optional cache time-to-live in seconds (overridden by the {@code x-chth-cache-ttl} header if present)
     * @param idle     optional cache max-idle in seconds (overridden by the {@code x-chth-cache-idle} header if present)
     * @return the formatted response body (typically the attachment filename)
     * @throws Exception if the upload or cache operation fails
     */
	public String handleFileUpload(HttpServletRequest request, HttpServletResponse response,
								   @RequestParam("file") MultipartFile file,
	                			   @RequestParam(required = false, name = "id") String id,
	                			   @RequestParam(required = false, name = "ttl") String ttl,
								   @RequestParam(required = false, name = "idle") String idle) throws Exception {
		Base64.getEncoder().encodeToString(file.getBytes());
		return formatResponseContent(request,response,this.add(request, response, id, file.getOriginalFilename(), file.getBytes(),ttl,idle));
	}

	@GetMapping(value = ATTACHMENTS_API_OPERATION_PATH, produces = {"application/json","text/plain"})
	@Operation(operationId = "listAttachments", summary = "List file attachments",
			description= "Lists attachments cached for later processing")
	@Parameters({
			@Parameter(name = "id", description = "The unique id to use for the attachment(s)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="uuid")),
			@Parameter(name = ATTACHMENTS_ID, description = "The unique id for the attachment(s)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="uuid")),
	})

	@ApiResponses(value = {
			@ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(example = "[\"attachment.txt\"]")) }),
	} )

    /**
     * Returns a list of cached attachment filenames for the given identifier.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param id       optional attachment identifier (overridden by the {@code x-chth-attachments-id} header if present)
     * @return the formatted JSON array of attachment filenames
     * @throws Exception if the cache lookup fails
     */
	public String getList(HttpServletRequest request, HttpServletResponse response,
								   @RequestParam(required = false, name = "id") String id) throws Exception {
		return formatResponseContent(request,response,this.list(request, response, id));
	}

	@DeleteMapping(value = ATTACHMENTS_API_OPERATION_PATH, produces = {"application/json","text/plain"})
	@Operation(summary = "Removes a file attachment",
			description= "Removes a file attachment from later processing")
	@Parameters({
			@Parameter(name = "id", description = "The unique id to use for the attachment(s)", in = ParameterIn.QUERY, schema = @Schema(type = "string", example ="uuid")),
			@Parameter(name = CACHE_KEY, description = "The name of the file to remove", in = ParameterIn.HEADER, schema = @Schema(type = "string", example = "attachment.txt")),
			@Parameter(name = ATTACHMENTS_ID, description = "The unique id for the attachment(s)", in = ParameterIn.HEADER, schema = @Schema(type = "string", example ="uuid")),
	})

	@ApiResponses(value = {
			@ApiResponse(responseCode = "200", description = "Ok", content = { @Content(mediaType = "application/json", schema = @Schema(type = "string", example = "attachment.txt")) }),
			@ApiResponse(responseCode = "400", description = "The id is missing", content = @Content(mediaType = "application/json", schema = @Schema(type = "string"))),
	} )

    /**
     * Removes a cached attachment by identifier and optional filename.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param id       optional attachment identifier (overridden by the {@code x-chth-attachments-id} header if present)
     * @param filename optional filename of the attachment to remove (overridden by the {@code x-chth-cache-key} header if present)
     * @return the formatted response body confirming deletion
     * @throws Exception if the cache removal fails
     */
	public String delete(HttpServletRequest request, HttpServletResponse response,
						  @RequestParam(required = false, name = "id") String id,
						 @Parameter(description = "The name of the file to remove") @RequestParam(required = false, name = "filename") String filename) throws Exception {
		return formatResponseContent(request,response,this.remove(request, response, id, filename));
	}

    /**
     * Stores a file attachment in the cache via the {@link Attachments} SDK.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param id       attachment identifier (header takes precedence over parameter)
     * @param filename the original filename of the attachment
     * @param bytes    the raw file bytes
     * @param ttl      cache time-to-live in seconds (header takes precedence over parameter)
     * @param idle     cache max-idle in seconds (header takes precedence over parameter)
     * @return the stored attachment filename from the exchange body
     * @throws Exception if the cache put operation fails
     */
	protected String add (HttpServletRequest request, HttpServletResponse response, String id, String filename, byte[] bytes, String ttl, String idle) throws Exception {
		return withRequestContext(response, attachments.add (
				request.getHeader(ATTACHMENTS_ID)!= null ? request.getHeader(ATTACHMENTS_ID) : id,
				filename,
				bytes,
				request.getHeader(CACHE_TTL) != null ? request.getHeader(CACHE_TTL) : ttl,
				request.getHeader(CACHE_IDLE) != null ? request.getHeader(CACHE_IDLE) : idle
		)).getBody();
	}
    /**
     * Removes a file attachment from the cache via the {@link Attachments} SDK.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param id       attachment identifier (header takes precedence over parameter)
     * @param filename the filename (cache key) of the attachment to remove (header takes precedence over parameter)
     * @return the operation result from the exchange body
     * @throws Exception if the cache remove operation fails
     */
	protected String remove (HttpServletRequest request, HttpServletResponse response, String id, String filename) throws Exception {
		return withRequestContext(response, attachments.remove (
				request.getHeader(ATTACHMENTS_ID)!= null ? request.getHeader(ATTACHMENTS_ID) : id,
				request.getHeader(CACHE_KEY) != null ? request.getHeader(CACHE_KEY) : filename
		)).getBody();
	}

    /**
     * Lists cached attachment filenames via the {@link Attachments} SDK.
     *
     * @param request  the current HTTP servlet request
     * @param response the current HTTP servlet response
     * @param id       attachment identifier (header takes precedence over parameter)
     * @return the list of cached attachment filenames from the exchange body
     * @throws Exception if the cache list operation fails
     */
	protected List<String> list (HttpServletRequest request, HttpServletResponse response, String id) throws Exception {
		return withRequestContext(response, attachments.list(
				request.getHeader(ATTACHMENTS_ID)!= null ? request.getHeader(ATTACHMENTS_ID) : id
		)).getBody();
	}
}
