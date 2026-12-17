package io.github.falphir.hub.service;

import java.util.List;

import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AdminUserService {

    private final AdminUserRepository repository;
    private final AdminRoleRepository roles;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;

    public AdminUserService(AdminUserRepository repository, AdminRoleRepository roles, PasswordEncoder encoder,
            ApplicationEventPublisher events, AuditLog audit) {
        this.audit = audit;
        this.roles = roles;
        this.repository = repository;
        this.encoder = encoder;
        this.events = events;
    }

    @Transactional
    public AdminUser create(String username, String password) {
        if (repository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Admin '" + username + "' already exists");
        }
        AdminUser admin = new AdminUser(username, encoder.encode(password));
        admin.setRoles(List.of(roles.findByOwnerTrue()));
        repository.save(admin);
        audit.record("admin.create", username, null);
        events.publishEvent(HubEvent.admins());
        return admin;
    }

    @Transactional(readOnly = true)
    public List<AdminUser> list() {
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public AdminUser get(String username) {
        return byUsername(username);
    }

    /** An admin changing their own password, which needs no permission. */
    @Transactional
    public void changePassword(String username, String newPassword) {
        AdminUser admin = byUsername(username);
        admin.changePassword(encoder.encode(newPassword));
        audit.record("admin.edit", username, "password changed");
        events.publishEvent(HubEvent.admins());
    }

    private AdminUser byUsername(String username) {
        return repository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown admin"));
    }

    /** Updates an admin's password and/or enabled state. Either argument may be null to leave it unchanged. */
    @Transactional
    public AdminUser update(Long id, String newPassword, Boolean enabled) {
        AdminUser admin = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown admin"));
        if (Boolean.FALSE.equals(enabled)) {
            requireAnotherEnabledAdmin(id);
        }
        if (newPassword != null) {
            admin.changePassword(encoder.encode(newPassword));
        }
        if (enabled != null) {
            admin.setEnabled(enabled);
        }
        // what changed, never the password itself
        java.util.List<String> changes = new java.util.ArrayList<>();
        if (newPassword != null) changes.add("password changed");
        if (enabled != null) changes.add(enabled ? "enabled" : "disabled");
        audit.record("admin.edit", admin.getUsername(), changes.isEmpty() ? null : String.join(", ", changes));
        events.publishEvent(HubEvent.admins());
        return admin;
    }

    @Transactional
    public void delete(Long id) {
        AdminUser admin = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown admin"));
        requireAnotherEnabledAdmin(id);
        repository.delete(admin);
        audit.record("admin.delete", admin.getUsername(), null);
        events.publishEvent(HubEvent.admins());
    }

    private void requireAnotherEnabledAdmin(Long excludingId) {
        if (repository.countByEnabledTrueAndIdNot(excludingId) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot remove the last admin");
        }
    }
}
