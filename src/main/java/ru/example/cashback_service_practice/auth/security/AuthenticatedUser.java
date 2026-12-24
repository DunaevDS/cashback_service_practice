package ru.example.cashback_service_practice.auth.security;

/** Идентифицирует пользователя в контексте Spring Security. */
public record AuthenticatedUser(Long id, String username, String role) {

    /** Создаёт представление аутентифицированного пользователя. */
    public AuthenticatedUser {
    }
}
