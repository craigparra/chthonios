package org.chthonios.iac.model.core;

import org.chthonios.iac.model.core.ResourceScopeSpec.Ref;
import java.util.List;

public record ResourceScopePolicySpec(List<Ref> required) {}
