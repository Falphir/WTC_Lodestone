package io.github.falphir.hub.service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The ranked roles admins are given. Every change is limited by {@link AdminHierarchy}. */
@Service
public class AdminRoleService {

    private final AdminRoleRepository roles;
    private final AdminUserRepository admins;
    private final AdminHierarchy hierarchy;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;

    public AdminRoleService(AdminRoleRepository roles, AdminUserRepository admins, AdminHierarchy hierarchy,
            ApplicationEventPublisher events, AuditLog audit) {
        this.roles = roles;
        this.admins = admins;
        this.hierarchy = hierarchy;
        this.events = events;
        this.audit = audit;
    }

    /** Highest rank first. */
    @Transactional(readOnly = true)
    public List<AdminRole> list() {
        return roles.findAllByOrderByPositionAscIdAsc();
    }

    /** Ranked below every other role until it's moved up. */
    @Transactional
    public AdminRole create(String name, Set<String> permissionKeys) {
        Set<Permission> permissions = permissions(permissionKeys);
        requireNameFree(name, null);
        List<AdminRole> all = list();
        AdminRole role = new AdminRole(name, all.get(all.size() - 1).getPosition() + 1, permissions);
        AdminHierarchy.Actor actor = hierarchy.current();
        actor.requireManage(role);
        actor.requireGrant(Set.of(), permissions);
        roles.save(role);
        changed("role.create", name, describe(permissions));
        return role;
    }

    @Transactional
    public AdminRole edit(Long id, String name, Set<String> permissionKeys) {
        Set<Permission> permissions = permissions(permissionKeys);
        AdminRole role = find(id);
        AdminHierarchy.Actor actor = hierarchy.current();
        actor.requireManage(role);
        requireNameFree(name, id);
        Set<Permission> before = role.getPermissions();
        actor.requireGrant(before, permissions);

        List<String> changes = new ArrayList<>();
        if (!role.getName().equals(name)) changes.add("renamed from " + role.getName());
        for (Permission p : Permission.values()) {
            if (permissions.contains(p) && !before.contains(p)) changes.add("+" + p.key());
            if (!permissions.contains(p) && before.contains(p)) changes.add("-" + p.key());
        }
        boolean managedAdmins = actor.canManageAdmins();
        role.change(name, permissions);
        // possible when it's the lower of the actor's own roles: they'd have no way back
        if (managedAdmins && !actor.canManageAdmins()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That would take admins.manage away from your own account");
        }
        changed("role.edit", name, changes.isEmpty() ? null : String.join(", ", changes));
        return role;
    }

    @Transactional
    public void delete(Long id) {
        AdminRole role = find(id);
        hierarchy.current().requireManage(role);
        long holders = admins.countByRolesId(id);
        if (holders > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "%s is still assigned to %d admin%s"
                    .formatted(role.getName(), holders, holders == 1 ? "" : "s"));
        }
        roles.delete(role);
        changed("role.delete", role.getName(), null);
    }

    /**
     * Re-ranks the roles the caller may manage, highest first. They trade places among themselves, so
     * nothing moves above a role the caller can't touch.
     */
    @Transactional
    public List<AdminRole> reorder(List<Long> ids) {
        AdminHierarchy.Actor actor = hierarchy.current();
        List<AdminRole> movable = list().stream().filter(actor::canManage).toList();
        Map<Long, AdminRole> byId = movable.stream().collect(Collectors.toMap(AdminRole::getId, Function.identity()));
        if (ids.size() != movable.size() || !new HashSet<>(ids).equals(byId.keySet())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "List every role ranked below yours, once each. The roles may have changed: reload and try again");
        }
        List<Integer> positions = movable.stream().map(AdminRole::getPosition).toList();
        for (int i = 0; i < ids.size(); i++) byId.get(ids.get(i)).setPosition(positions.get(i));
        changed("role.order", "Roles", ids.stream().map(id -> byId.get(id).getName()).collect(Collectors.joining(", ")));
        return list();
    }

    static Permission permission(String key) {
        return Permission.of(key).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown permission '" + key + "'"));
    }

    private static Set<Permission> permissions(Set<String> keys) {
        Set<Permission> permissions = EnumSet.noneOf(Permission.class);
        keys.forEach(key -> permissions.add(permission(key)));
        return permissions;
    }

    private AdminRole find(Long id) {
        return roles.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown role"));
    }

    private void requireNameFree(String name, Long exceptId) {
        roles.findByName(name).filter(other -> !other.getId().equals(exceptId)).ifPresent(other -> {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "There's already a role called '" + other.getName() + "'");
        });
    }

    private void changed(String action, String target, String detail) {
        audit.record(action, target, detail);
        events.publishEvent(HubEvent.admins());
    }

    private static String describe(Set<Permission> permissions) {
        return permissions.isEmpty() ? null : permissions.stream().map(Permission::key).collect(Collectors.joining(", "));
    }
}
