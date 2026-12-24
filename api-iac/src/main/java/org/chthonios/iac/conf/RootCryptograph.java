package org.chthonios.iac.conf;

import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.CryptographSpec;
import org.chthonios.iac.model.core.ResourceMetadata;
import org.chthonios.iac.service.ResourceRepository;
import org.chthonios.iac.service.controller.CryptographController;
import org.chthonios.iac.service.controller.CryptographMutator;
import org.chthonios.iac.service.controller.StoreAndForwardController;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * Creates the {@code chthonios} Cryptograph in a database that already has its roles.
 *
 * <p>Those roles say that only the holder of this Cryptograph may create one, and nobody holds it yet. This uses the
 * same controllers as a request does, without the one that checks roles. Only {@link ResourceInitialiser} calls it, and
 * it raises no event.</p>
 *
 * @since 1.0.0
 */
@Component
public class RootCryptograph {

    private final ResourceRepository repository;
    private final EncryptionService encryption;
    private final ObjectMapper mapper;

    /** Creates the writer over IAC's own database. */
    public RootCryptograph(ResourceRepository repository, EncryptionService encryption, ObjectMapper mapper) {
        this.repository = repository;
        this.encryption = encryption;
        this.mapper = mapper;
    }

    /**
     * Stores the Cryptograph with a digest of its key.
     *
     * @param key the Chthonios passphrase
     * @throws Exception if the resource cannot be stored
     */
    public void create(String key) throws Exception {
        new CryptographMutator(
                new StoreAndForwardController(
                        new CryptographController("iac.chthonios.org/v1", "Cryptograph", repository, encryption, mapper),
                        repository),
                encryption).createResource(cryptograph(key));
    }

    /** The key is the credential. The encryption passphrase and salt only need to be secret and stable. */
    static Cryptograph cryptograph(String key) {
        return new Cryptograph(new ResourceMetadata(ResourceInitialiser.CRYPTOGRAPH_NAME, null),
                new CryptographSpec(key, UUID.randomUUID().toString(), UUID.randomUUID().toString(), 1));
    }
}
