package com.krikbuzz.auth;

import com.krikbuzz.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(1)
public class AdminSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminSeedRunner.class);

    private final AuthService authService;
    private final AppProperties properties;

    public AdminSeedRunner(AuthService authService, AppProperties properties) {
        this.authService = authService;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.seed().enabled()) {
            return;
        }
        AppProperties.SeedUser admin = properties.admin();
        if (admin != null && admin.email() != null && !admin.email().isBlank()) {
            authService.ensureSeedUser(admin.name(), admin.email(), admin.password(), UserRole.ADMIN);
            log.info("Verified seeded admin user ({})", admin.email());
        }
        AppProperties.SeedUser fan = properties.fan();
        if (fan != null && fan.email() != null && !fan.email().isBlank()) {
            authService.ensureSeedUser(fan.name(), fan.email(), fan.password(), UserRole.FAN);
            log.info("Verified seeded fan user ({})", fan.email());
        }
    }
}
