package org.chthonios.notify.conf;

import org.chthonios.core.model.RemoteExchange;
import org.chthonios.core.model.user.ResolveReply;
import org.chthonios.core.model.user.ResolveRequest;
import org.chthonios.core.sdk.Iam;
import org.chthonios.core.sdk.Messages;
import org.chthonios.core.sdk.Users;
import org.chthonios.notify.send.ClientGrant;
import org.chthonios.notify.send.Dispatcher;
import org.chthonios.notify.service.NotifyService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.bus.Headers.USER_STATUS;
import static org.chthonios.core.conf.Properties.AUDIENCE_USER;

/**
 * The service's outbound clients. api-user's resolve authenticates as {@code chthonios.service.notify.clients.user}
 * ({@code user:resolve} on the user audience) with a bearer fetched for each notification; api-message sends
 * authenticate as {@code chthonios.service.notify.clients.message} ({@code message:send} on the message audience)
 * through the one {@link Dispatcher}, whose in-flight cap spans every notification. A client whose settings are
 * missing refuses every grant without asking IAM. Secrets and tokens are never logged.
 */
@Configuration(proxyBeanMethods = false)
public class NotifyClients {
    static final String RESOLVE_SCOPE = "user:resolve";
    static final String SEND_SCOPE = "message:send";
    private static final String AUDIENCE_MESSAGE =
            "${chthonios.service.message.audience:https://service-message-v1.dev.chthonios.org}";

    /** A client credential and the audience it asks for. The secret is never printed. */
    record Client(String id, String secret, String audience) {
        /** Gets an access token for this client. Fails when the client is not configured. */
        ClientGrant.Bearer grant(Iam iam, String realm, String scope, String correlationId) throws Exception {
            if (id == null || id.isBlank() || secret == null || secret.isBlank() || audience == null || audience.isBlank()) {
                throw new IllegalStateException("Notify client not configured");
            }
            return new ClientGrant(iam, correlationId).grant(realm, id, secret, audience, scope);
        }

        @Override public String toString() { return "Client[id=" + id + "]"; }
    }

    /** api-user's resolve, as {@code Users.resolve(ResolveRequest, Map)}. */
    @FunctionalInterface
    interface ResolveCall {
        /** Asks the user service where to reach each recipient. */
        RemoteExchange<ResolveReply> resolve(ResolveRequest request, Map<String, String> headers) throws Exception;
    }

    /** Provides the dispatcher, with its own client for the message service. */
    @Bean
    public Dispatcher notifyDispatcher(Messages messages, @Qualifier("iamClient") Iam iam, NotifySettings settings,
                                       @Value("${chthonios.service.notify.clients.message.id:}") String id,
                                       @Value("${chthonios.service.notify.clients.message.secret:}") String secret,
                                       @Value(AUDIENCE_MESSAGE) String audience) {
        return new Dispatcher(messages::send, tokens(iam, new Client(id, secret, audience)), settings);
    }

    /** Provides the recipient resolver, with its own client for the user service. */
    @Bean
    public NotifyService.Resolver notifyResolver(Users users, @Qualifier("iamClient") Iam iam,
                                                 @Value("${chthonios.service.notify.clients.user.id:}") String id,
                                                 @Value("${chthonios.service.notify.clients.user.secret:}") String secret,
                                                 @Value(AUDIENCE_USER) String audience) {
        return resolver(iam, users::resolve, new Client(id, secret, audience));
    }

    /** Returns the source of tokens for sending messages. */
    static Dispatcher.Tokens tokens(Iam iam, Client client) {
        return (realm, correlationId) -> client.grant(iam, realm, SEND_SCOPE, correlationId);
    }

    /**
     * Fetches a resolve bearer for each call. A refused grant, no reply, or anything but a 200 with a reply throws a
     * {@link NotifyService.ResolveFailure} naming only the cause and api-user's status.
     */
    static NotifyService.Resolver resolver(Iam iam, ResolveCall users, Client client) {
        return (realm, request, correlationId) -> {
            String token;
            try {
                token = client.grant(iam, realm, RESOLVE_SCOPE, correlationId).token();
            } catch (InterruptedException interrupted) {
                throw interrupted;
            } catch (Exception refused) {
                throw NotifyService.ResolveFailure.noGrant();
            }
            var reply = users.resolve(request, Map.of("Authorization", "Bearer " + token, CORRELATION_ID, correlationId));
            if (reply == null) throw NotifyService.ResolveFailure.noReply();
            String status = reply.getHeader(USER_STATUS);
            if (!"200".equals(status) || reply.getBody() == null) throw NotifyService.ResolveFailure.status(status);
            return reply.getBody();
        };
    }
}
