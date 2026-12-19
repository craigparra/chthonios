package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.chthonios.iac.model.core.ResourceScopeSpec.Ref;

/**
 * Lets a recipient scope or a namespace use a source scope, optionally following its changes and passing the grant on.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ResourceScopeBindingSpec(Ref source, Ref recipient, String namespace, Boolean follows, Boolean onward) {}
