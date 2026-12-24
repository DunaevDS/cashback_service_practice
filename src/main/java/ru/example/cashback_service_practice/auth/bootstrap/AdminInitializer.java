package ru.example.cashback_service_practice.auth.bootstrap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import ru.example.cashback_service_practice.auth.entity.User;
import ru.example.cashback_service_practice.auth.repository.UserRepository;

import java.nio.charset.StandardCharsets;

/** Создаёт первоначального администратора из настроек при запуске. */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String username;
    private final String password;

    /** Подключает хранилище, BCrypt и настройки администратора. */
    public AdminInitializer(UserRepository userRepository, PasswordEncoder passwordEncoder,
                            @Value("${cashback.admin.username:}") String username,
                            @Value("${cashback.admin.password:}") String password) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.username = username;
        this.password = password;
    }

    /** Создаёт администратора, если настройки заполнены и имя ещё свободно. */
    @Override
    public void run(ApplicationArguments args) {
        if (username.isBlank() || password.isBlank() || userRepository.existsByUsername(username)) {
            return;
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Admin password must not exceed 72 UTF-8 bytes");
        }
        try {
            userRepository.saveAndFlush(User.create(username, passwordEncoder.encode(password), "ADMIN"));
            log.info("Created configured administrator: {}", username);
        } catch (DataIntegrityViolationException exception) {
            // Другая копия приложения могла создать учётную запись после проверки.
            if (!userRepository.existsByUsername(username)) {
                throw exception;
            }
        }
    }
}
