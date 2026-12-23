package com.krikbuzz.auth.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Ignores any client-supplied extra fields (such as spoofed "role").
 * Role is always forced to "fan" server-side.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SignupRequest(
        @NotBlank(message = "email is required")
        @Email(message = "email must be valid")
        @Size(max = 255)
        String email,

        @NotBlank(message = "password is required")
        @Size(min = 6, max = 72, message = "password must be between 6 and 72 characters")
        String password,

        @NotBlank(message = "name is required")
        @Size(min = 1, max = 80, message = "name must be between 1 and 80 characters")
        String name
) {
    public SignupRequest {
        if (email != null) {
            email = email.trim();
        }
    }
}
