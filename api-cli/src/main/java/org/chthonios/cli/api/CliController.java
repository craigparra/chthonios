package org.chthonios.cli.api;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.Parameter;
import org.chthonios.cli.CliUtils;
import org.chthonios.cli.model.CliRequest;
import org.chthonios.cli.sdk.Cli;
import org.chthonios.core.api.AbstractApi;
import org.chthonios.core.auth.BasicSignIn;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.sdk.Iam;
import io.swagger.v3.oas.annotations.ExternalDocumentation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.bus.Headers.CLI_ARGS;
import static org.chthonios.core.bus.Headers.CLI_CHANNEL;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.core.conf.Properties.*;

@Tag(name = "CLI Service", description = "CLI service interface.", externalDocs = @ExternalDocumentation(description = "Source Code Repository", url = "https://github.com/craigparra/chthonios"))
/**
 * REST controller exposing the Chthonios CLI service over HTTP.
 *
 * <p>Accepts CLI commands via HTTP GET (query parameters) and POST (form-encoded or body),
 * translates them into a {@link CliRequest}, and delegates
 * execution to the {@link Cli} service adapter.
 *
 * @author Chthonios
 * @since 1.0.0
 */
@SecurityRequirement(name = "bearerAuth")
@SecurityRequirement(name = "basicAuth")
@ApiResponses({
        @ApiResponse(responseCode = "401", description = "The token is missing, invalid or expired",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))}),
        @ApiResponse(responseCode = "403", description = "The token is for another service, or lacks the scope or role that this needs",
                content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})})
@RestController()
@RequestMapping(CLI_API_PATH)
@CrossOrigin
public class CliController extends AbstractApi {

    private final Cli cliServiceAdapter;
    private final BasicSignIn basic;

    CliController(Cli cli, Iam iam, @Value(CLI_BASIC_AUTH) boolean enabled,
                  @Value(IAC_REALMS) List<String> realms, @Value(AUDIENCE_IAC) String iacAudience) {
        cliServiceAdapter = cli;
        basic = enabled ? new BasicSignIn(iam, null, realms.getFirst(), iacAudience) : null;
    }

    @Value(AUDIENCE_CLI)
    private String audience;

    /** {@inheritDoc} */
    @Override
    protected String getAudience() {
        return audience;
    }

    /** Only advertise Basic sign-in when the CLI can exchange credentials. */
    @Override
    protected boolean offersBasic() {
        return basic != null;
    }

    private String basicHeader(HttpServletRequest request) throws InvalidCredentialException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !("Basic".equalsIgnoreCase(header) || header.regionMatches(true, 0, "Basic ", 0, 6))) {
            return null;
        }
        if (!offersBasic()) throw new InvalidCredentialException("Basic sign-in is disabled");
        return header;
    }

    @GetMapping(value = "/", produces = {"text/plain", "text/html", "application/json", "application/yaml"})
    @Operation(summary = "Executes a command", description = "Executes the command that the headers and query name")
    @Parameter(name = CLI_ARGS + "1", in = ParameterIn.HEADER, description = "The first word of the command. Send the "
            + "rest in headers that end in 2, 3 and so on. Any query parameter is added to the command too, as name or name=value",
            schema = @Schema(type = "string", example = "ctl"))
    @Parameter(name = CLI_CHANNEL, in = ParameterIn.HEADER, description = "How to render the output. The web console when left out",
            schema = @Schema(type = "string", allowableValues = {"web", "console", "slack"}))
    @ApiResponse(responseCode = "200", description = "The command's output, as text or as a structured result", content = {
            @Content(mediaType = "text/plain", schema = @Schema(type = "string")),
            @Content(mediaType = "text/html", schema = @Schema(type = "string")),
            @Content(mediaType = "application/json"), @Content(mediaType = "application/yaml")})
    @ApiResponse(responseCode = "400", description = "The command is unknown or its arguments are invalid",
            content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})

    /**
     * Handles HTTP GET requests by parsing CLI arguments from query parameters.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @return the formatted CLI response
     * @throws Exception if command execution fails
     */
    public Object getExecute(HttpServletRequest request, HttpServletResponse response) throws Exception {
        return executeAndFormat(request, response, null);
    }

    @PostMapping(value = "/", consumes = {MediaType.APPLICATION_FORM_URLENCODED_VALUE, "text/plain", "text/html", "application/json", "application/yaml"}, produces = {"text/html", "text/plain", "application/json", "application/yaml"})
    @Operation(summary = "Executes a command with input",
            description = "Executes the command that the headers and query name, with the body as its input")
    @Parameter(name = CLI_ARGS + "1", in = ParameterIn.HEADER, description = "The first word of the command. Send the "
            + "rest in headers that end in 2, 3 and so on. Any query parameter is added to the command too, as name or name=value",
            schema = @Schema(type = "string", example = "ctl"))
    @Parameter(name = CLI_CHANNEL, in = ParameterIn.HEADER, description = "How to render the output. The web console when left out",
            schema = @Schema(type = "string", allowableValues = {"web", "console", "slack"}))
    @ApiResponse(responseCode = "200", description = "The command's output, as text or as a structured result", content = {
            @Content(mediaType = "text/plain", schema = @Schema(type = "string")),
            @Content(mediaType = "text/html", schema = @Schema(type = "string")),
            @Content(mediaType = "application/json"), @Content(mediaType = "application/yaml")})
    @ApiResponse(responseCode = "400", description = "The command is unknown or its arguments are invalid",
            content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})

    /**
     * Handles HTTP POST requests with an optional request body payload.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param content  the request body (file content, JSON, YAML, or plain text)
     * @return the formatted CLI response
     * @throws Exception if command execution fails
     */
    public Object postExecute(HttpServletRequest request, HttpServletResponse response, @RequestBody String content) throws Exception {
        return executeAndFormat(request, response, content);
    }

    /**
     * Executes the web form directly so that arguments, including passphrases, stay out of URLs.
     *
     * @param request the web console request
     * @param response the command response
     * @param args the command line submitted by the form
     * @return the formatted CLI response
     * @throws Exception if execution fails
     */
    @PostMapping(value = "/parse", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = {"text/html", "text/plain"})
    @Operation(summary = "Parses and executes a command line",
            description = "Executes the command line in the form field args, and renders the output for the web console")
    @ApiResponse(responseCode = "200", description = "The command's output, as text or as a structured result", content = {
            @Content(mediaType = "text/plain", schema = @Schema(type = "string")),
            @Content(mediaType = "text/html", schema = @Schema(type = "string")),
            @Content(mediaType = "application/json"), @Content(mediaType = "application/yaml")})
    @ApiResponse(responseCode = "400", description = "The command is unknown or its arguments are invalid",
            content = {@Content(mediaType = "application/json", schema = @Schema(type = "string")), @Content(mediaType = "text/plain", schema = @Schema(type = "string"))})
    public Object postParse(HttpServletRequest request, HttpServletResponse response,
                            @RequestParam("args") String args) throws Exception {
        var result = execute(request, response, null, CliUtils.parseCommandLine(args));
        return formatResponseContent(request, response, result);
    }

    /**
     * Extracts CLI arguments and headers, then delegates to the CLI service adapter.
     *
     * @param request  the HTTP servlet request
     * @param response the HTTP servlet response
     * @param content  optional request body content
     * @return the CLI execution result
     * @throws Exception if execution fails
     */
    protected Object execute(HttpServletRequest request, HttpServletResponse response, String content) throws Exception {
        return execute(request, response, content, null);
    }

    private Object execute(HttpServletRequest request, HttpServletResponse response, String content, String[] formArgs)
            throws Exception {
        var headers = getHeaders(request);
        try {
            String authorization = basicHeader(request);
            if (authorization != null && !headers.containsKey(IAM_TOKEN)) {
                ThreadLocalState.putCorrelationId(headers.get(CORRELATION_ID));
                headers.put(IAM_TOKEN, basic.token(authorization));
            }
            if (formArgs != null) headers.put(CLI_CHANNEL, "web");
            var args = formArgs == null ? getArgs(request, headers) : formArgs;
            return withRequestContext(response,
                    cliServiceAdapter.execute(args, unmarshallRequestContent(request, content), headers)).getBody();
        } finally {
            clear();
        }
    }

    private String[] getArgs(HttpServletRequest request, Map<String, String> headers) {

        var args = new ArrayList<String>();
        //extract cli args from custom header values and remove
        var keys = headers.keySet().stream().toList();
        var size = keys.size();
        for (int i = 1; i < size + 1; i++) {
            var key = CLI_ARGS + i;
            if (headers.containsKey(key)) {
                args.add(headers.get(key));
                headers.remove(key);
            }
        }

        //add query parameter as tuples, or singles
        var queryParams = request.getParameterMap().entrySet().stream().toList();

        for (var tuple : queryParams) {
            var key = tuple.getKey();
            var val = tuple.getValue()[0];
            if (StringUtils.isNotEmpty(val))
                args.add(key + "=" + val);
            else
                args.add(key);
        }
        return args.toArray(new String[args.size()]);
    }

    private String executeAndFormat(HttpServletRequest request, HttpServletResponse response, String content)
            throws Exception {
        String result = formatResponseContent(request, response, execute(request, response, content));
        String channel = request.getHeader(CLI_CHANNEL);
        // Only the web renderer escapes its output for inclusion in an HTML page.
        return "console".equalsIgnoreCase(channel) || "slack".equalsIgnoreCase(channel)
                ? escapeIfHtml(response, result) : result;
    }

    /** Refusals raised outside the command renderer also carry untrusted text. */
    @Override
    protected String getExceptionResponse(HttpServletRequest request, HttpServletResponse response, Exception exception)
            throws Exception {
        return escapeIfHtml(response, super.getExceptionResponse(request, response, exception));
    }

    private String escapeIfHtml(HttpServletResponse response, String message) {
        return response.getContentType() != null && response.getContentType().startsWith(MediaType.TEXT_HTML_VALUE)
                ? HtmlUtils.htmlEscape(message, StandardCharsets.UTF_8.name()) : message;
    }

    @Override
    /**
     * Formats the CLI response body according to the {@code Accept} header.
     *
     * <p>Supports {@code application/json}, {@code application/yaml}, {@code text/plain},
     * and {@code text/html}; defaults to JSON when no matching MIME type is found.
     *
     * @param <T>      the type of the content object
     * @param request  the HTTP servlet request (used to inspect the Accept header)
     * @param response the HTTP servlet response (used to set Content-Type)
     * @param content  the response content to format
     * @return the serialised response string
     * @throws Exception if serialisation fails
     */
    protected <T> String formatResponseContent(HttpServletRequest request, HttpServletResponse response, T content) throws Exception {
        if (StringUtils.isNotEmpty(response.getHeader("Content-Type"))) {
            return content.toString();
        }

        String accepts = request.getHeader("Accept");
        if (accepts != null) {
            String res = null;
            // The list of MIME-types acceptable by the client
            String[] acceptable = accepts.split(",");
            // Return the first applicable format (default JSON)
            for (String mime : acceptable) {
                switch (mime) {
                    case "json":
                    case "application/json":
                        res = toJson(content);
                        response.setHeader("Content-Type", "application/json");
                        break;
                    case "yaml":
                    case "application/yaml":
                        res = toYaml(content);
                        response.setHeader("Content-Type", "application/yaml");
                        break;
                    case "text":
                    case "text/plain":
                        res = content instanceof String text ? text : toJson(content);
                        response.setHeader("Content-Type", "text/plain");
                        break;
                    case "text/html":
                        // A structured result has not passed through the web renderer.
                        if (content instanceof String text) {
                            res = text;
                            response.setHeader("Content-Type", "text/html");
                        } else {
                            res = toJson(content);
                            response.setHeader("Content-Type", "application/json");
                        }
                }
            }
            if (res == null) {
                res = toJson(content);
                response.setHeader("Content-Type", "application/json");
            }
            return res;
        } else {
            response.setHeader("Content-Type", "application/json");
            return toJson(content);
        }
    }

}
