package io.github.falphir.hub.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The admin accounts. Who may change which is {@link AdminHierarchy}'s to say. */
@Service
public class AdminUserService {

    private final AdminUserRepository repository;
    private final AdminRoleRepository roles;
    private final AdminHierarchy hierarchy;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;

    public AdminUserService(AdminUserRepository repository, AdminRoleRepository roles, AdminHierarchy hierarchy,
            PasswordEncoder encoder, ApplicationEventPublisher events, AuditLog audit) {
        this.audit = audit;
        this.roles = roles;
        this.hierarchy = hierarchy;
        this.repository = repository;
        this.encoder = encoder;
        this.events = events;
    }

    /** Without any roles the account can sign in and do nothing. */
    @Transactional
    public AdminUser create(String username, String password, List<Long> roleIds) {
        if (repository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Admin '" + username + "' already exists");
        }
        AdminUser admin = new AdminUser(username, encoder.encode(password));
        Set<AdminRole> given = rolesById(roleIds);
        AdminHierarchy.Actor actor = hierarchy.current();
        actor.requireAssign(given);
        actor.requireGrant(Set.of(), AdminUser.effectivePermissions(given, Map.of()));
        admin.setRoles(given);
        repository.save(admin);
        audit.record("admin.create", username, given.isEmpty() ? null : names(given));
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

    /**
     * @param password  a new one, or null
     * @param enabled   whether they can sign in, or null
     * @param roleIds   every role they should have, or null
     * @param overrides every exception to what the roles give, by permission key: true adds it, false takes
     *                  it away. Null leaves them as they are, empty clears them.
     */
    public record Patch(String password, Boolean enabled, List<Long> roleIds, Map<String, Boolean> overrides) {}

    /** Changes what the patch sets and leaves the rest. All of it is checked before anything changes. */
    @Transactional
    public AdminUser update(Long id, Patch patch) {
        AdminUser admin = find(id);
        AdminHierarchy.Actor actor = hierarchy.current();
        if (actor.is(admin)) {
            if (patch.enabled() != null || patch.roleIds() != null || patch.overrides() != null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "You can't change your own access");
            }
        } else {
            actor.requireManage(admin);
        }

        Set<AdminRole> rolesBefore = admin.getRoles();
        Set<AdminRole> rolesAfter = patch.roleIds() == null ? rolesBefore : rolesById(patch.roleIds());
        Map<Permission, Boolean> overrides = patch.overrides() == null ? admin.getOverrides() : overrides(patch.overrides());
        actor.requireAssign(difference(rolesBefore, rolesAfter));
        Set<Permission> permissionsAfter = AdminUser.effectivePermissions(rolesAfter, overrides);
        actor.requireGrant(admin.effectivePermissions(), permissionsAfter);
        if (patch.password() != null) actor.requireSetPassword(permissionsAfter);
        if (Boolean.FALSE.equals(patch.enabled()) || rolesAfter.stream().noneMatch(AdminRole::isOwner)) {
            requireAnotherOwner(admin);
        }

        // what changed, never the password itself
        List<String> changes = new ArrayList<>();
        if (patch.password() != null) {
            admin.changePassword(encoder.encode(patch.password()));
            changes.add("password changed");
        }
        if (patch.enabled() != null) {
            admin.setEnabled(patch.enabled());
            changes.add(patch.enabled() ? "enabled" : "disabled");
        }
        if (!difference(rolesBefore, rolesAfter).isEmpty()) {
            admin.setRoles(rolesAfter);
            changes.add("roles: " + (rolesAfter.isEmpty() ? "none" : names(rolesAfter)));
        }
        if (!overrides.equals(admin.getOverrides())) {
            admin.setOverrides(overrides);
            changes.add("exceptions: " + (overrides.isEmpty() ? "none" : overrides.entrySet().stream()
                    .map(e -> (e.getValue() ? "+" : "-") + e.getKey().key()).collect(Collectors.joining(", "))));
        }
        audit.record("admin.edit", admin.getUsername(), changes.isEmpty() ? null : String.join(", ", changes));
        events.publishEvent(HubEvent.admins());
        return admin;
    }

    @Transactional
    public void delete(Long id) {
        AdminUser admin = find(id);
        AdminHierarchy.Actor actor = hierarchy.current();
        if (actor.is(admin)) throw new ResponseStatusException(HttpStatus.CONFLICT, "You can't delete your own account");
        actor.requireManage(admin);
        requireAnotherOwner(admin);
        repository.delete(admin);
        audit.record("admin.delete", admin.getUsername(), null);
        events.publishEvent(HubEvent.admins());
    }

    private AdminUser find(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown admin"));
    }

    /** Someone must always be able to undo any of this. Nothing to check unless {@code admin} is an Owner. */
    private void requireAnotherOwner(AdminUser admin) {
        // ponytail: two Owners removing each other at the same moment both pass; lock the Owner role if that ever matters
        if (admin.isOwner() && !repository.existsByEnabledTrueAndIdNotAndRolesOwnerTrue(admin.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This is the last Owner who can sign in");
        }
    }

    private Set<AdminRole> rolesById(List<Long> ids) {
        if (ids == null) return Set.of();
        Set<Long> wanted = new HashSet<>(ids);
        List<AdminRole> found = roles.findAllById(wanted);
        if (found.size() != wanted.size()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown role");
        return Set.copyOf(found);
    }

    private static Map<Permission, Boolean> overrides(Map<String, Boolean> byKey) {
        Map<Permission, Boolean> overrides = new EnumMap<>(Permission.class);
        byKey.forEach((key, granted) -> overrides.put(AdminRoleService.permission(key), granted));
        return overrides;
    }

    /** What's in one and not the other. Both come from the same transaction, so a role is one object. */
    private static Set<AdminRole> difference(Set<AdminRole> a, Set<AdminRole> b) {
        Set<AdminRole> difference = new HashSet<>(a);
        difference.addAll(b);
        difference.removeIf(role -> a.contains(role) && b.contains(role));
        return difference;
    }

    private static String names(Collection<AdminRole> roles) {
        return roles.stream().sorted(Comparator.comparingInt(AdminRole::getPosition)).map(AdminRole::getName)
                .collect(Collectors.joining(", "));
    }
}
