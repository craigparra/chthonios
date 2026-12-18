package org.chthonios.core.model.user;

import com.fasterxml.jackson.annotation.JsonInclude;

/** A person's directory card. Carries no source anchor or source name. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserCard(String subject, String displayName, String email, String title, String department,
                       String division, String company, String location, String phone, String mobile,
                       String manager) {}
