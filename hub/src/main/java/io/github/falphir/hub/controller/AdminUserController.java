package io.github.falphir.hub.controller;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.service.AdminHierarchy;
import io.github.falphir.hub.service.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/users")
@Tag(name = "Admin", description = "Staff-only management endpoints")
@SecurityRequirement(name = "adminLogin")
@SecurityRequirement(name = "adminToken")
@PreAuthorize("hasAuthority('admins.manage')")
public class AdminUserController {

    private final AdminUserService adminUsers;
    private final AdminHierarchy hierarchy;

    public AdminUserController(AdminUserService adminUsers, AdminHierarchy hierarchy) {
        this.adminUsers = adminUsers;
        this.hierarchy = hierarchy;
    }

    @GetMapping
    @Operation(summary = "List admins")
    public List<AdminView> list() {
        AdminHierarchy.Actor actor = hierarchy.current();
        return adminUsers.list().stream().map(a -> AdminView.from(a, actor)).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create an admin",
            description = "Without `roleIds` the account can sign in and do nothing. 403 for a role ranked at or above yours.")
    public AdminView create(@Valid @RequestBody CreateAdminRequest request) {
        return AdminView.from(adminUsers.create(request.username(), request.password(), request.roleIds()), hierarchy.current());
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Change an admin's password, enabled state, roles or permission exceptions",
            description = "Only non-null fields are changed. 403 unless they're ranked below you (Owners manage each other) "
                    + "or if it gives a permission you don't have. 409 for your own access, or the last Owner's.")
    public AdminView update(@PathVariable Long id, @Valid @RequestBody UpdateAdminRequest request) {
        return AdminView.from(adminUsers.update(id, new AdminUserService.Patch(request.password(), request.enabled(),
                request.roleIds(), request.overrides())), hierarchy.current());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an admin", description = "403 unless they're ranked below you, 409 for yourself or the last Owner.")
    public void delete(@PathVariable Long id) {
        adminUsers.delete(id);
    }

    public record CreateAdminRequest(
            @Schema(example = "carol")
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9_-]{3,64}", message = "3-64 letters, numbers, _ and - only") String username,

            @Schema(example = "a-strong-password")
            @NotBlank @Size(min = 8, max = 100) String password,

            List<@NotNull Long> roleIds) {}

    public record UpdateAdminRequest(
            @Size(min = 8, max = 100) String password,
            Boolean enabled,
            @Schema(description = "Every role they should have, replacing the ones they do") List<@NotNull Long> roleIds,
            @Schema(description = "Every exception to what the roles give, replacing the current ones: true adds the "
                    + "permission, false takes it away", example = "{\"servers.power\": true, \"bans.manage\": false}")
            Map<@NotNull String, @NotNull Boolean> overrides) {}

    public record RoleRef(Long id, String name) {}

    /**
     * @param roles       highest rank first
     * @param permissions what they can do, roles and exceptions taken together
     * @param manageable  whether you may change or delete them
     */
    public record AdminView(Long id, String username, boolean enabled, Instant createdAt, List<RoleRef> roles,
            Map<String, Boolean> overrides, List<String> permissions, boolean manageable) {
        static AdminView from(AdminUser a, AdminHierarchy.Actor actor) {
            Map<String, Boolean> overrides = new TreeMap<>();
            a.getOverrides().forEach((permission, granted) -> overrides.put(permission.key(), granted));
            return new AdminView(a.getId(), a.getUsername(), a.isEnabled(), a.getCreatedAt(),
                    a.getRoles().stream().sorted(Comparator.comparingInt(AdminRole::getPosition))
                            .map(r -> new RoleRef(r.getId(), r.getName())).toList(),
                    overrides, a.effectivePermissions().stream().map(Permission::key).toList(), actor.canManage(a));
        }
    }
}
