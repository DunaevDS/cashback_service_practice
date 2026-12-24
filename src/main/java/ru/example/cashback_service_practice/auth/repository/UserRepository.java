package ru.example.cashback_service_practice.auth.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.example.cashback_service_practice.auth.entity.User;

import java.util.Optional;

/** Предоставляет доступ к учётным записям. */
public interface UserRepository extends JpaRepository<User, Long> {

    /** Ищет пользователя по имени. */
    Optional<User> findByUsername(String username);

    /** Проверяет, занято ли имя пользователя. */
    boolean existsByUsername(String username);
}
