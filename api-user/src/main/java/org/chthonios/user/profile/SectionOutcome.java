package org.chthonios.user.profile;

import tools.jackson.databind.JsonNode;

/**
 * What one section produced. Status is {@code ok}, {@code failed} or {@code unknown}. The body is null unless ok and
 * stays inside the service; the wire profile carries status and error only. Error is a fixed code, never exception text.
 */
public record SectionOutcome(String name, String status, JsonNode body, String error) {}
