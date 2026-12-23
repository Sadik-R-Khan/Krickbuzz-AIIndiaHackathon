package com.krikbuzz.auth.dto;

import com.krikbuzz.auth.User;
import com.krikbuzz.auth.UserRole;

import java.util.UUID;

public record UserDto(
        UUID id,
        String email,
        String name,
        UserRole role
) {
    public static UserDto from(User user) {
        return new UserDto(
                user.getId(),
                user.getEmail(),
                user.getName(),
                user.getRole()
        );
    }
}
