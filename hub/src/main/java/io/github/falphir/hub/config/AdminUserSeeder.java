package io.github.falphir.hub.config;

import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;

/** Creates the admins listed in lodestone.admins that don't already exist in the database. */
@Component
public class AdminUserSeeder implements ApplicationRunner {

    private static final Logger LOGGER = LoggerFactory.getLogger(AdminUserSeeder.class);

    private final AdminUserRepository repository;
    private final AdminRoleRepository roles;
    private final LodestoneProperties properties;
    private final PasswordEncoder encoder;

    public AdminUserSeeder(AdminUserRepository repository, AdminRoleRepository roles, LodestoneProperties properties,
            PasswordEncoder encoder) {
        this.roles = roles;
        this.repository = repository;
        this.properties = properties;
        this.encoder = encoder;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.admins() == null) return;
        for (LodestoneProperties.Admin admin : properties.admins()) {
            if (repository.existsByUsername(admin.username())) continue;
            Optional<AdminRole> role = admin.role() == null || admin.role().isBlank()
                    ? Optional.of(roles.findByOwnerTrue()) : roles.findByName(admin.role());
            // roles can be renamed, so this mustn't stop the hub booting; nor may it fall back to Owner
            if (role.isEmpty()) {
                LOGGER.error("Not creating admin '{}': there is no role called '{}'", admin.username(), admin.role());
                continue;
            }
            AdminUser user = new AdminUser(admin.username(), encoder.encode(admin.password()));
            user.setRoles(List.of(role.get()));
            repository.save(user);
        }
    }
}
