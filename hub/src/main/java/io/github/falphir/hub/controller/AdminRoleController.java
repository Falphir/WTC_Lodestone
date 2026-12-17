package io.github.falphir.hub.controller;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.service.AdminHierarchy;
import io.github.falphir.hub.service.AdminRoleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/roles")
@Tag(name = "Admin", description = "Staff-only management endpoints")
@SecurityRequirement(name = "adminLogin")
@SecurityRequirement(name = "adminToken")
@PreAuthorize("hasAuthority('admins.manage')")
public class AdminRoleController {

    private final AdminRoleService roles;
    private final AdminHierarchy hierarchy;

    public AdminRoleController(AdminRoleService roles, AdminHierarchy hierarchy) {
        this.roles = roles;
        this.hierarchy = hierarchy;
    }

    @GetMapping
    @Operation(summary = "List roles", description = "Highest rank first.")
    public List<RoleView> list() {
        return views(roles.list());
    }

    @GetMapping("/permissions")
    @Operation(summary = "List permissions", description = "Every permission a role or an account can be given.")
    public List<PermissionView> permissions() {
        return Arrays.stream(Permission.values()).map(p -> new PermissionView(p.key(), p.description())).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a role", description = "It's ranked last. 403 if it holds a permission you don't have.")
    public RoleView create(@Valid @RequestBody RoleRequest request) {
        return RoleView.from(roles.create(request.name().strip(), request.permissions()), hierarchy.current());
    }

    @PutMapping("/{id}")
    @Operation(summary = "Change a role's name and permissions",
            description = "Applies at once to everyone who has it. 403 unless it's ranked below yours, or if it adds a "
                    + "permission you don't have.")
    public RoleView edit(@PathVariable Long id, @Valid @RequestBody RoleRequest request) {
        return RoleView.from(roles.edit(id, request.name().strip(), request.permissions()), hierarchy.current());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a role", description = "409 while an admin still has it.")
    public void delete(@PathVariable Long id) {
        roles.delete(id);
    }

    @PutMapping("/order")
    @Operation(summary = "Re-rank roles",
            description = "Takes the ids of every role ranked below yours, highest first, and returns all roles. "
                    + "409 if that isn't exactly the set you may manage.")
    public List<RoleView> reorder(@Valid @RequestBody OrderRequest request) {
        return views(roles.reorder(request.ids()));
    }

    private List<RoleView> views(List<AdminRole> all) {
        AdminHierarchy.Actor actor = hierarchy.current();
        return all.stream().map(r -> RoleView.from(r, actor)).toList();
    }

    public record RoleRequest(
            @Schema(example = "Event staff") @NotBlank @Size(max = 64) String name,
            @Schema(example = "[\"servers.view\", \"servers.power\"]") @NotNull Set<@NotNull String> permissions) {}

    public record OrderRequest(@NotNull List<@NotNull Long> ids) {}

    public record PermissionView(String key, String description) {}

    /**
     * @param owner      the role with every permission, which can't be changed
     * @param manageable whether you may edit, delete and move it
     * @param assignable whether you may give it to an admin, or take it away
     */
    public record RoleView(Long id, String name, boolean owner, List<String> permissions, boolean manageable,
            boolean assignable) {
        static RoleView from(AdminRole r, AdminHierarchy.Actor actor) {
            return new RoleView(r.getId(), r.getName(), r.isOwner(), r.getPermissions().stream().map(Permission::key).toList(),
                    actor.canManage(r), actor.canAssign(r));
        }
    }
}
