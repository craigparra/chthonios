package org.chthonios.iac.model.core;

import org.chthonios.iac.model.core.ResourceScopeSpec.Ref;
import java.util.List;

/** Names the scopes that a matching change must have observed. */
public record ResourceScopePolicySpec(List<Ref> required) {}
