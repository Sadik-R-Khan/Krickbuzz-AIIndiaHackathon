package com.krikbuzz.auth;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

public enum UserRole {
    FAN("fan"),
    ADMIN("admin");

    private final String value;

    UserRole(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public String springAuthority() {
        return "ROLE_" + name();
    }

    @JsonCreator
    public static UserRole fromValue(String raw) {
        if (raw == null) {
            return FAN;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "admin" -> ADMIN;
            default -> FAN;
        };
    }
}
