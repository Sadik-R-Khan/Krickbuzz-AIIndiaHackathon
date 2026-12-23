package com.krikbuzz.auth;

import java.util.UUID;

public record UserPrincipal(
        UUID id,
        String email,
        String name,
        UserRole role
) {
}
