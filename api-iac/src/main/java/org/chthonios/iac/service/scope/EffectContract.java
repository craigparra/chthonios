package org.chthonios.iac.service.scope;

import java.lang.annotation.*;
import java.util.Set;
import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.service.controller.*;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.repository.DatabaseResourceRepository;
import org.chthonios.iac.service.publication.PublishRequest;

/** Inspect every actual decorator, never infer safety from a registered name
 * or superclass. The execute entry point can be called with a CRUD spelling. */
public final class EffectContract {
    /** How the effects of a controller behave in a protected operation. */
    public enum Mode { TRANSACTIONAL, DURABLE_INTENT, UNSUPPORTED }

    /** Trusted server code only. All methods must be rollback-safe and retryable,
     * with no independent transactions or external effects. Not inherited. */
    @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE)
    public @interface Contained {}

    private static final Set<Class<?>> DECORATORS = Set.of(RoleBasedAuthenticationController.class,
            ResourceSchemaValidationController.class, ResourceLogPolicyController.class,
            ResourceLogPolicyBindingController.class, CryptographMutator.class,
            CloudEventDestinationController.class, AliasesController.class, CustomResourceDefinitionController.class,
            ResourcePublicationPolicyController.class, ResourcePublicationPolicyBindingController.class,
            RoleController.class, RoleBindingController.class, StoreAndForwardController.class,
            AsyncStoreAndForwardController.class, CustomResourceAdviceController.class);
    private static final Set<Class<?>> READ_ONLY = Set.of(DocumentContentController.class, DocumentController.class,
            RouteCompiler.class, RuleSetCompiler.class);
    private static final Set<Class<?>> CRUD = Set.of(ProducerController.class, TemplateController.class,
            ExpressionController.class, PredicateController.class, RuleSessionController.class, RuleSetController.class,
            RouteController.class);

    private final ResourceController controller;
    private final boolean execute;

    /** Creates the contract for a controller, for execution or for storage. */
    public EffectContract(ResourceController controller, boolean execute) {
        this.controller = controller;
        this.execute = execute;
    }

    /** Returns how a verb's effects behave. Any controller not known to be safe is unsupported. */
    Mode classify(Address target, String verb) {
        boolean read = !execute && ("get".equals(verb) || "list".equals(verb));
        Mode mode = Mode.TRANSACTIONAL;
        ResourceController current = controller;
        while (current instanceof DelegatingController decorator) {
            var type = current.getClass();
            if (!DECORATORS.contains(type) && !(read && READ_ONLY.contains(type))
                    && !type.isAnnotationPresent(Contained.class)) return Mode.UNSUPPORTED;
            if (type == CloudEventDestinationController.class && execute && PublishRequest.VERB.equals(verb)) {
                if (target == null || !PublishRequest.API.equals(target.type().apiVersion())
                        || !PublishRequest.KIND.equalsIgnoreCase(target.type().kind())) return Mode.UNSUPPORTED;
                mode = Mode.DURABLE_INTENT;
            }
            current = decorator.getDelegate();
        }
        if (current == null) return Mode.UNSUPPORTED;
        var type = current.getClass();
        if (type == NoopController.class || type == ResourceIndexPolicyController.class
                || type.isAnnotationPresent(Contained.class)) return mode;
        if (execute) return type == CryptographController.class ? mode : Mode.UNSUPPORTED;
        if (!CRUD.contains(type) && type != CryptographController.class) return Mode.UNSUPPORTED;
        // These leaves inherit DefaultController's configurable patch operator.
        // Only admit lifecycle methods that the exact implementation overrides.
        return switch (verb) {
            case "get", "list", "create" -> mode;
            case "update" -> type == RuleSessionController.class ? Mode.UNSUPPORTED : mode;
            case "delete" -> type == TemplateController.class ? Mode.UNSUPPORTED : mode;
            default -> Mode.UNSUPPORTED;
        };
    }

    /** Refuses a verb whose effects cannot be protected. */
    public void require(RepositoryParticipation writer, String api, String kind, String verb) throws BadRequestException {
        if (writer == null && ScopeOperation.active() == null) return;
        var target = new Address(new TypeKey(api,kind),"","");
        if (classify(target,verb) == Mode.UNSUPPORTED) rejectUnsafe(writer);
    }

    /** Direct callers must admit a delegate before calling even its metadata methods. */
    public void requireDirect(ResourceRepository repository, String verb) throws BadRequestException {
        if (classify(null, verb) == Mode.UNSUPPORTED)
            rejectUnsafe(repository instanceof DatabaseResourceRepository database ? database.writer() : null);
    }

    /**
     * Refuses an unsafe effect when the operation is protected, or when scopes are configured. Rolls the operation
     * back.
     */
    public static void rejectUnsafe(RepositoryParticipation writer) throws BadRequestException {
        var operation = ScopeOperation.active();
        if (operation != null ? operation.protectedWrite() : writer != null && writer.configured()) {
            if (operation != null) operation.rollback();
            throw new BadRequestException("Unsupported protected operation");
        }
    }
}
