package org.chthonios.iac.service.scope;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.Callable;
import org.apache.commons.codec.digest.DigestUtils;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.core.model.auth.AuthenticationDetails;
import org.chthonios.iac.service.ResourceAuthenticator;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.bus.Headers.IAM_AUTH_DETAILS;
import static org.chthonios.iac.service.scope.ScopeTypes.require;

/** Runs under the writer's serializable configuration fence, before membership maintenance. */
@Component
final class ConditionalCommit {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final PolicyIndex index;
    private final BasisService bases;

    ConditionalCommit(ScopeCatalog catalog, BasisService bases) {
        this.index = catalog.policies();
        this.bases = bases;
    }

    /** Records that a conditional operation was accepted. */
    record Receipt(String operationId, Instant issuedAt) {}
    private record Permission(Address target, String verb) {
        /** Requires the caller to be allowed to use a verb on a target. */
        void authorize(ResourceAuthenticator view) throws Exception {
            var type = target.type();
            view.authenticateResource(type.apiVersion(), type.kind(), target.namespace(), target.name(), verb);
        }
    }
    private record Access(Set<Permission> targets, List<Address> scopes) {}
    /** The state of one conditional operation, including the permissions and stamps read at its start. */
    record Attempt(ResourceAuthenticator original, UUID epoch, List<Stamp> vector, String digest,
                   Receipt receipt, boolean replay) {}

    /** Trusted adapter passes the complete input bytes including any options.
     * A receipt acknowledges the committed operation, never a fresh approval. */
    Optional<Receipt> execute(Request request, byte[] exactInput, Callable<Void> work) throws Exception {
        var coordinator = index.coordinator();
        String input = DigestUtils.sha256Hex(exactInput);
        return coordinator.run(request, input, () -> {
            var attempt = Objects.requireNonNull(coordinator.current().condition());
            if (!attempt.replay()) work.call();
            return Optional.ofNullable(attempt.receipt());
        });
    }

    private String digest(Request request, String input) throws InvalidBasis {
        String details = ThreadLocalState.headers.get().get(IAM_AUTH_DETAILS);
        if (details == null || details.isBlank()) throw new InvalidBasis();
        var caller = JSON.readValue(details, AuthenticationDetails.class);
        return DigestUtils.sha256Hex(JSON.writeValueAsBytes(List.of(
                bases.context(), caller.realm(), caller.subject(), request, input)));
    }

    /**
     * Starts a conditional operation. Fixes the caller's permissions, checks the operation's ID and finds an earlier
     * receipt.
     */
    void begin(ScopeOperation operation, String input) throws Exception {
        var request = operation.request();
        var view = index.authority().operationView(request.verb());
        view.freezeAuthority();
        if (request.target() != null) new Permission(request.target(), request.verb()).authorize(view);
        UUID epoch = index.authority().epoch();
        String digest = null;
        Receipt receipt = null;
        if (input != null && !request.preview()) {
            String id = request.operationId();
            require(id != null && !id.isBlank() && id.length() <= 512, "Invalid operation ID");
            digest = digest(request, input);
            var rows = index.jdbc().queryForList("select * from scope_receipt where operation_id=?", id);
            if (!rows.isEmpty()) {
                var row = rows.getFirst();
                if (!digest.equals(row.get("request_digest"))) throw new InvalidBasis();
                var access = JSON.readValue((String) row.get("permissions"), Access.class);
                for (var permission : access.targets()) permission.authorize(view);
                try {
                    for (var scope : access.scopes()) index.authority().require(scope, "condition", view);
                } catch (UnauthorisedAccessException denied) {
                    throw new InvalidBasis();
                }
                receipt = new Receipt(id, Instant.ofEpochMilli(((Number) row.get("issued_at")).longValue()));
                operation.condition(new Attempt(view, epoch, List.of(), digest, receipt, true));
                return;
            }
            receipt = new Receipt(id, Instant.ofEpochMilli(System.currentTimeMillis()));
        }
        var vector = request.token().isPresent()
                ? bases.verify(request.token().get(), Set.of(), null, view) : List.<Stamp>of();
        operation.condition(new Attempt(view, epoch, vector, digest, receipt, false));
        preflight(operation, request);
    }

    /** Checks a nested request before its work runs. Requires the basis to cover the scopes it always needs. */
    void preflight(ScopeOperation operation, Request request) throws Exception {
        if (request.target() == null) return;
        var attempt = operation.condition();
        if (request != operation.request()) new Permission(request.target(), request.verb()).authorize(attempt.original());
        var required = new ScopeRequirements(index).unconditional(request);
        if (!attempt.vector().stream().map(Stamp::scope).toList().containsAll(required)) throw new InvalidBasis();
    }

    private Set<Permission> permissions(ScopeOperation operation) throws InvalidBasis {
        var targets = new LinkedHashSet<Permission>();
        for (var request : operation.actions()) {
            if (request.token().isPresent() && !request.token().equals(operation.request().token()))
                throw new InvalidBasis();
            if (request.target() != null) targets.add(new Permission(request.target(), request.verb()));
        }
        for (var change : operation.changes()) {
            for (var image : List.of(change.before(), change.after())) {
                if (image.isEmpty()) continue;
                for (var verb : PolicyIndex.verbs(change)) targets.add(new Permission(image.get().address(), verb));
            }
        }
        return targets;
    }

    private boolean ambiguousEdit(ScopeOperation operation, Attempt attempt) {
        if (operation.editsGrant()) return true;
        if (attempt.epoch().equals(index.authority().epoch())) return false;
        // Implicit creation of an unparented namespace adds no inherited
        // authority. Any other authority change needs its own operation.
        boolean plainNamespace = false;
        for (var change : operation.changes()) {
            for (var side : List.of(change.before(), change.after())) {
                if (side.isEmpty()) continue;
                var image = side.get();
                var type = image.address().type();
                if (!ScopeAuthority.affectsAccess(type)) continue;
                if (ScopeAuthority.changesAuthority(image)) return true;
                plainNamespace = true;
            }
        }
        return !plainNamespace;
    }

    /**
     * Checks the whole operation before it commits, using the caller's current permissions and the scopes that its
     * changes require.
     */
    void check(ScopeOperation operation) throws Exception {
        var attempt = operation.condition();
        if (attempt.replay()) return;
        var targets = permissions(operation);
        var current = attempt.original().recheckAuthority(operation.request().verb());
        for (var target : targets) target.authorize(current);
        var required = new ScopeRequirements(index).required(operation);
        var token = operation.request().token();
        if (token.isEmpty() && !required.isEmpty()) throw new InvalidBasis();
        if (token.isPresent()) {
            if (ambiguousEdit(operation, attempt)) throw new InvalidBasis();
            bases.verify(token.get(), required, attempt.vector(), current);
        }
        if (attempt.receipt() != null) {
            var access = new Access(targets, attempt.vector().stream().map(Stamp::scope).toList());
            index.jdbc().update("""
                    insert into scope_receipt(operation_id,issued_at,request_digest,permissions) values(?,?,?,?)
                    """, attempt.receipt().operationId(), attempt.receipt().issuedAt().toEpochMilli(), attempt.digest(),
                    JSON.writeValueAsString(access));
        }
    }
}
