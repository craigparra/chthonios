package org.chthonios.iac.service.controller;

import org.chthonios.core.lang.BadRequestException;
import org.chthonios.iac.model.core.Aliases;
import org.chthonios.iac.model.core.Resource;
import org.chthonios.iac.service.ResourceLocalCache;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Decorator controller for the {@code Aliases} resource kind.
 *
 * <p>Normalises alias names to lower-case and checks for conflicts with existing aliases
 * before create and update operations. Invalidates the aliases cache in
 * {@link ResourceLocalCache} after a successful create, update, or delete.</p>
 *
 * @since 1.0.0
 */
public class AliasesController extends DelegatingController {

    private final ResourceLocalCache resourceLocalCache;

    public AliasesController(ResourceController delegate, ResourceLocalCache resourceLocalCache) {
        super(delegate);
        this.resourceLocalCache = resourceLocalCache;
    }

    @Override
    protected Resource beforeCreate(Resource resource) throws Exception {
        Aliases aliases = (Aliases) resource;
        aliases.spec.names = aliases.spec.names.stream().map(String::toLowerCase).toList();
        checkAvailability(aliases, false);
        return aliases;
    }

    @Override
    protected Resource beforeUpdate(Resource resource) throws Exception {
        Aliases aliases = (Aliases) resource;
        aliases.spec.names = aliases.spec.names.stream().map(String::toLowerCase).toList();
        checkAvailability(aliases, true);
        return aliases;
    }

    private void checkAvailability(Aliases aliases, boolean excludeSelf) throws Exception {
        var cache = resourceLocalCache.getAliases();
        if (excludeSelf) {
            synchronized (cache) {
                cache = cache.entrySet()
                        .stream()
                        .filter(entry -> !entry.getValue().equals(aliases.spec.apiVersion + "/" + aliases.spec.kind))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            }
        }
        for (String alias : aliases.spec.names) {
            String ckind = cache.get(alias);
            if (ckind != null)
                throw new BadRequestException(String.format("Alias '%s' already exists for '%s'", alias, ckind));
        }
    }
}
