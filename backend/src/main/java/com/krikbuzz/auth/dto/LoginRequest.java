package com.krikbuzz.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "email is required")
        @Size(max = 255)
        String email,

        @NotBlank(message = "password is required")
        @Size(max = 72)
        String password
) {
    public LoginRequest {
        if (email != null) {
            email = email.trim();
        }
    }
}
