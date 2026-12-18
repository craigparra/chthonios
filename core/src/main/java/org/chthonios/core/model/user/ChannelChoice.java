package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

/** One delivery channel a person prefers: a transport (such as {@code im} or {@code mail}) and, optionally, a provider. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChannelChoice(String transport, String provider) {}
