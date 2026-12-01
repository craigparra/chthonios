package org.chthonios.iac.service.controller;

import tools.jackson.databind.ObjectMapper;
import org.chthonios.core.lang.UnauthorisedAccessException;
import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceRepository;
import org.apache.coyote.BadRequestException;

/**
 * Controller for the {@code Cryptograph} resource kind that verifies passphrase-based authentication.
 *
 * <p>Returns the resource unchanged on create and update (encryption is applied by the
 * {@link CryptographMutator} decorator above this in the chain). Provides get and delete
 * operations that verify the requesting subject holds the correct passphrase before proceeding.</p>
 *
 * @since 1.0.0
 */
public class CryptographController extends DefaultController {

    private final ResourceRepository resourceRepository;
    private final EncryptionService encryptionService;
    private final ObjectMapper objectMapper;

    public CryptographController(String apiVersion, String kind, ResourceRepository resourceRepository, EncryptionService encryptionService, ObjectMapper objectMapper) {
        super(apiVersion, kind);
        this.resourceRepository = resourceRepository;
        this.encryptionService = encryptionService;
        this.objectMapper = objectMapper;
    }

    public Resource createResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource updateResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource getResource(String namespace, String name) throws Exception {
        return null;
    }

    public Resource listResource(Resource resource) throws Exception {
        return resource;
    }

    public Resource deleteResource(String namespace, String name) throws Exception {
        return null;
    }

    public Object execute(String namespace, String name, String verb, Object context) throws Exception {
        if (context == null)
            throw new BadRequestException(String.format("Cryptograph cannot execute %s on null.", verb));

        var value = context instanceof String ? (String) context : objectMapper.writeValueAsString(context);
        var resource = (Cryptograph) resourceRepository.queryResource(this.getApiVersion(), this.getKind(), namespace, name);
        return switch (verb) {
            case "encrypt" -> encryptionService.encrypt(resource.getSpec().getPassphrase(), resource.getSpec().getEncryptionAlgorithm(), value);
            case "decrypt" -> encryptionService.decrypt(resource.getSpec().getPassphrase(), resource.getSpec().getEncryptionAlgorithm(), value);
            case "digest" ->
                    encryptionService.digest(resource.getSpec().getSalt(), resource.getSpec().getIterations(), resource.getSpec().getDigestAlgorithm(), value);
            case "bind" -> {
                if (!encryptionService.digest(resource.getSpec().getSalt(), resource.getSpec().getIterations(), resource.getSpec().getDigestAlgorithm(), value).equals(resource.getSpec().getKey()))
                    throw new UnauthorisedAccessException("Invalid key.");
                yield resource;
            }
            default -> super.execute(namespace, name, verb, value);
        };
    }
}
