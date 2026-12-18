package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Outcome of one profile section: status is ok, failed or unknown. Error is a short reason, never a raw exception. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SectionResult(String name, String status, String error) {}
