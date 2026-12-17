package io.github.falphir.hub.service;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminUserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Who may manage whom. Holding admins.manage isn't enough on its own: it reaches only the accounts and
 * roles ranked below your own, and can't hand out a permission you don't have. Owners also manage
 * each other.
 */
@Component
public class AdminHierarchy {

    private final AdminUserRepository admins;

    public AdminHierarchy(AdminUserRepository admins) {
        this.admins = admins;
    }

    /** The signed-in admin. Outside a request there's nobody to limit, so that actor may do anything. */
    public Actor current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth instanceof AnonymousAuthenticationToken) return new Actor(null);
        return new Actor(admins.findByUsername(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "This account no longer exists")));
    }

    /** @param user null for the hub itself */
    public record Actor(AdminUser user) {

        public boolean is(AdminUser other) {
            return user != null && user.getId().equals(other.getId());
        }

        public boolean canManageAdmins() {
            return user == null || user.effectivePermissions().contains(Permission.ADMINS_MANAGE);
        }

        private boolean outranks(int rank) {
            return user == null || user.isOwner() || user.rank() < rank;
        }

        /** Not their own account: that has its own, narrower rules. */
        public boolean canManage(AdminUser other) {
            return !is(other) && outranks(other.rank());
        }

        /** Edit, delete or reorder it. Nobody changes the Owner role. */
        public boolean canManage(AdminRole role) {
            return !role.isOwner() && outranks(role.getPosition());
        }

        /** Give it to an account, or take it away. Only an Owner can with the Owner role. */
        public boolean canAssign(AdminRole role) {
            return outranks(role.getPosition());
        }

        void requireManage(AdminUser other) {
            if (!canManage(other)) throw forbidden("You can only manage admins ranked below you");
        }

        void requireManage(AdminRole role) {
            if (role.isOwner()) throw forbidden("The Owner role can't be changed");
            if (!canManage(role)) throw forbidden("You can only manage roles ranked below yours");
        }

        void requireAssign(Collection<AdminRole> roles) {
            if (!roles.stream().allMatch(this::canAssign)) {
                throw forbidden("You can only give or take away roles ranked below yours");
            }
        }

        /** Going from {@code before} to {@code after} mustn't add a permission the actor lacks. */
        void requireGrant(Set<Permission> before, Set<Permission> after) {
            Set<Permission> added = EnumSet.copyOf(after);
            added.removeAll(before);
            requireHeld(added, "You can't give a permission you don't have: ");
        }

        /** Whoever sets an account's password can sign in as it, so it mustn't do anything they can't. */
        void requireSetPassword(Set<Permission> accountPermissions) {
            requireHeld(accountPermissions, "You can't change the password of an account with a permission you don't have: ");
        }

        private void requireHeld(Set<Permission> permissions, String refusal) {
            if (user == null) return;
            Set<Permission> beyond = EnumSet.copyOf(permissions);
            beyond.removeAll(user.effectivePermissions());
            if (!beyond.isEmpty()) {
                throw forbidden(refusal + beyond.stream().map(Permission::key).collect(Collectors.joining(", ")));
            }
        }

        private static ResponseStatusException forbidden(String reason) {
            return new ResponseStatusException(HttpStatus.FORBIDDEN, reason);
        }
    }
}
