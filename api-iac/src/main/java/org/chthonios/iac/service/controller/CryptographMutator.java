package org.chthonios.iac.service.controller;


import org.chthonios.encryption.service.EncryptionService;
import org.chthonios.iac.model.core.Cryptograph;
import org.chthonios.iac.model.core.Resource;
import org.apache.commons.lang3.StringUtils;

/**
 * Decorator controller that mutates {@code Cryptograph} resources by hashing the passphrase.
 *
 * <p>Before create and update operations, applies defaults (salt, iterations) and replaces the
 * plaintext passphrase with a hashed key produced by {@link EncryptionService}.
 * This ensures no plaintext passphrase is stored in the resource database.</p>
 *
 * @since 1.0.0
 */
public class CryptographMutator extends DelegatingController {

    protected EncryptionService encryptionService;

    public CryptographMutator(ResourceController delegate, EncryptionService encryptionService) {
        super(delegate);
        this.encryptionService = encryptionService;

    }

    private void setDefaults(Resource resource) {
        var cryptograph = (Cryptograph) resource;
        if (StringUtils.isEmpty(cryptograph.getSpec().getSalt()))
            cryptograph.getSpec().setSalt(cryptograph.getSpec().getPassphrase());
        if (cryptograph.getSpec().getIterations() == 0)
            cryptograph.getSpec().setIterations(1);
    }

    protected Resource beforeCreate(Resource resource) throws Exception {
        var cryptograph = (Cryptograph) resource;
        setDefaults(resource);
        cryptograph.getSpec().setKey(this.encryptionService.digest(
                cryptograph.getSpec().getSalt(),
                cryptograph.getSpec().getIterations(),
                cryptograph.getSpec().getDigestAlgorithm(),
                cryptograph.getSpec().getKey()
        ));
        return resource;
    }

    protected Resource afterCreate(Resource resource) throws Exception {
        return mask(resource);
    }

    protected Resource beforeUpdate(Resource resource) throws Exception {
        var cryptograph = (Cryptograph) resource;
        setDefaults(resource);
        cryptograph.getSpec().setKey(this.encryptionService.digest(
                cryptograph.getSpec().getSalt(),
                cryptograph.getSpec().getIterations(),
                cryptograph.getSpec().getDigestAlgorithm(),
                cryptograph.getSpec().getKey()
        ));
        return resource;
    }

    protected Resource afterUpdate(Resource resource) throws Exception {
        return mask(resource);
    }

    protected Resource afterDelete(Resource resource, String namespace, String name) throws Exception {
        return mask(resource);
    }

    protected Resource afterGet(String namespace, String name, Resource resource) throws Exception {
        return mask(resource);
    }

    protected Resource afterList(Resource resource) throws Exception {
        return mask(resource);
    }

    protected Resource mask(Resource resource) throws Exception {
        var cryptograph = (Cryptograph) resource;
        setDefaults(resource);
        cryptograph.getSpec().setKey(this.encryptionService.digest(
                cryptograph.getSpec().getSalt(),
                cryptograph.getSpec().getIterations(),
                cryptograph.getSpec().getDigestAlgorithm(),
                cryptograph.getSpec().getKey()
        ));
        cryptograph.getSpec().setPassphrase(this.encryptionService.digest(
                cryptograph.getSpec().getSalt(),
                cryptograph.getSpec().getIterations(),
                cryptograph.getSpec().getDigestAlgorithm(),
                cryptograph.getSpec().getPassphrase()
        ));
        cryptograph.getSpec().setSalt(this.encryptionService.digest(
                cryptograph.getSpec().getSalt(),
                cryptograph.getSpec().getIterations(),
                cryptograph.getSpec().getDigestAlgorithm(),
                cryptograph.getSpec().getSalt()
        ));
        cryptograph.getSpec().setIterations(0);
        return cryptograph;
    }

}
