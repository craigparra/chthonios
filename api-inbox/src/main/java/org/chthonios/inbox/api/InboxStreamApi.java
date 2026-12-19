package org.chthonios.inbox.api;

import jakarta.servlet.Filter;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.chthonios.core.lang.InvalidCredentialException;
import org.chthonios.core.lang.ServiceUnavailableException;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.inbox.conf.InboxDatabase.StreamQueries;
import org.chthonios.inbox.conf.InboxSecurity;
import org.chthonios.inbox.service.InboxAccess;
import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.stream.InboxFeed;
import org.chthonios.inbox.stream.InboxSubscription;
import org.springframework.beans.TypeMismatchException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.CancellationException;

import static org.chthonios.core.bus.Headers.IAM_TOKEN;
import static org.chthonios.inbox.service.InboxService.Action.READ;

/** Streams inbox changes as server-sent events. */
@RestController
@ConditionalOnWebApplication
public final class InboxStreamApi {
    private static final String SUBSCRIPTION = InboxSubscription.class.getName();
    private final HttpServletRequest request;
    private final InboxSecurity security;
    private final InboxAccess access;
    private final InboxFeed feed;
    private final InboxSubscription.Limits limits;

    /** Creates the stream API with its limits. */
    public InboxStreamApi(HttpServletRequest request, InboxSecurity security, InboxAccess access, InboxFeed feed,
                          @Value("${chthonios.service.inbox.stream.buffer-size:256}") int buffer,
                          @Value("${chthonios.service.inbox.stream.heartbeat-ms:15000}") long heartbeat,
                          @Value("${chthonios.service.inbox.stream.write-timeout-ms:30000}") long timeout) {
        this.request = request;
        this.security = security;
        this.access = access;
        this.feed = feed;
        this.limits = new InboxSubscription.Limits(buffer, heartbeat, timeout);
    }

    /** Opens a stream of an inbox's changes, after an optional snapshot or the last event received. */
    @GetMapping(path = {"/inbox/me/stream", "/inbox/inboxes/{name}/stream"}, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable(name = "name", required = false) String name,
                             @RequestParam(name = "snapshot", defaultValue = "false") boolean snapshot,
                             @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId)
            throws InvalidCredentialException, UnauthorisedAccessException {
        var caller = InboxApi.caller(SecurityContextHolder.getContext().getAuthentication());
        String target = InboxApi.target(name);
        var key = access.require(caller, target, READ);
        if (!"GET".equals(request.getMethod())) throw new IllegalArgumentException();
        String header = request.getHeader(IAM_TOKEN);
        String token = header != null ? header : new DefaultBearerTokenResolver().resolve(request);
        if (token == null) throw new InvalidCredentialException();
        feed.requireAvailable();
        String after = new StreamQueries().call(() -> {
            if (lastEventId != null) feed.validate(key, caller.subject(), lastEventId);
            else if (!snapshot) return feed.current(key, caller.subject());
            return lastEventId;
        });

        var subscription = new InboxSubscription(feed, key, caller.subject(), after, limits,
                () -> recheck(token, caller, target, key), ThreadLocalState.getCorrelationId());
        request.setAttribute(SUBSCRIPTION, subscription);
        return subscription.emitter();
    }

    private void recheck(String token, AuthenticationDetails initial, String target, InboxKey key) {
        try {
            var current = security.check(token);
            if (!key.equals(access.require(current, target, READ)) || !initial.subject().equals(current.subject())
                    || !initial.realm().equals(current.realm())) throw new CancellationException();
            // A refreshed introspection must never extend this subscription's original deadline.
            access.require(initial, target, READ);
        } catch (InvalidCredentialException | UnauthorisedAccessException | ServiceUnavailableException denied) {
            throw new CancellationException();
        }
    }

    /** Maps a failure to its HTTP status. A cursor that can no longer be used gets 410. */
    @ExceptionHandler
    ResponseEntity<Void> refuse(Exception failure) {
        return switch (failure) {
            case InvalidCredentialException e -> ResponseEntity.status(401).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer").build();
            case UnauthorisedAccessException e -> ResponseEntity.status(403).build();
            case InboxFeed.ResetRequired e -> ResponseEntity.status(410).build();
            case DataAccessException e -> ResponseEntity.status(503).build();
            case InboxFeed.Unavailable e -> ResponseEntity.status(503).build();
            case TypeMismatchException e -> ResponseEntity.badRequest().build();
            case IllegalArgumentException e -> ResponseEntity.badRequest().build();
            case InboxFeed.InvalidCursor e -> ResponseEntity.badRequest().build();
            default -> ResponseEntity.internalServerError().build();
        };
    }

    // MVC buffers sends until the emitter is initialized. Start only after the initial dispatch and
    // gate each converter write on Servlet readiness so a blocked socket cannot hold a snapshot open.
    /** Sends a stream's output through its subscription, which limits how long a write may take. */
    @Bean
    static FilterRegistrationBean<Filter> inboxStreamWrites() {
        var registration = new FilterRegistrationBean<Filter>((request, response, chain) -> {
            var output = new HttpServletResponseWrapper((HttpServletResponse) response) {
                ServletOutputStream stream;

                @Override public ServletOutputStream getOutputStream() throws IOException {
                    return stream == null ? super.getOutputStream() : stream;
                }
            };
            chain.doFilter(request, output);
            if (request.isAsyncStarted() && request.getAttribute(SUBSCRIPTION) instanceof InboxSubscription subscription) {
                output.stream = subscription.output(output.getOutputStream());
                subscription.start();
            }
        });
        registration.addUrlPatterns("/inbox/*");
        return registration;
    }
}
