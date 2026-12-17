package io.github.falphir.hub.controller;

import java.util.List;

import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.service.AdminUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in account itself: open to every admin, whatever their permissions. */
@RestController
@RequestMapping("/api/admin/me")
@Tag(name = "Admin", description = "Staff-only management endpoints")
@SecurityRequirement(name = "adminLogin")
@SecurityRequirement(name = "adminToken")
@PreAuthorize("hasRole('ADMIN')")
public class AdminMeController {

    private final AdminUserService adminUsers;

    public AdminMeController(AdminUserService adminUsers) {
        this.adminUsers = adminUsers;
    }

    @GetMapping
    @Operation(summary = "The signed-in admin", description = "Who this is, and what the account may do right now.")
    public MeView me(Authentication authentication) {
        return MeView.from(adminUsers.get(authentication.getName()));
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Change your own password", description = "Tokens already issued keep working until they expire.")
    public void changePassword(Authentication authentication, @Valid @RequestBody PasswordRequest request) {
        adminUsers.changePassword(authentication.getName(), request.password());
    }

    public record PasswordRequest(@NotBlank @Size(min = 8, max = 100) String password) {}

    public record MeView(String username, boolean owner,
            @Schema(example = "[\"servers.view\", \"bans.manage\"]") List<String> permissions) {
        static MeView from(AdminUser a) {
            return new MeView(a.getUsername(), a.isOwner(),
                    a.effectivePermissions().stream().map(Permission::key).toList());
        }
    }
}
