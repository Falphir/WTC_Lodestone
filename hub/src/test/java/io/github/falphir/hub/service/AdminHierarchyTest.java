package io.github.falphir.hub.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import io.github.falphir.hub.TestRoles;
import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;

/**
 * Who may manage whom, seen from a "lead": admins.manage and bans.manage, ranked between Owner and the
 * "helper" role. Ranks are far below the seeded ones, so the dev database's own roles don't matter.
 */
@SpringBootTest
@Transactional
class AdminHierarchyTest {

    @Autowired
    private AdminUserService users;

    @Autowired
    private AdminRoleService roleService;

    @Autowired
    private AdminRoleRepository roles;

    @Autowired
    private AdminUserRepository admins;

    private AdminRole leadRole;
    private AdminRole helperRole;
    private AdminUser owner;
    private AdminUser lead;
    private AdminUser helper;

    @BeforeEach
    void accounts() {
        leadRole = roles.save(new AdminRole("h-lead", 1000, EnumSet.of(Permission.ADMINS_MANAGE, Permission.BANS_MANAGE)));
        helperRole = roles.save(new AdminRole("h-helper", 1001, EnumSet.of(Permission.BANS_MANAGE)));
        owner = users.create("h-owner", "password", TestRoles.OWNER);
        lead = users.create("h-lead", "password", List.of(leadRole.getId()));
        helper = users.create("h-helper", "password", List.of(helperRole.getId()));
        signIn(lead);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void managesAccountsBelowButNotEqualOrAbove() {
        AdminUser peer = admins.save(account("h-peer", leadRole));

        assertThat(users.update(helper.getId(), patch("new-password", false, null, null)).isEnabled()).isFalse();
        refused(403, () -> users.update(peer.getId(), patch(null, false, null, null)));
        refused(403, () -> users.update(owner.getId(), patch("taken-over", null, null, null)));
        refused(403, () -> users.delete(owner.getId()));
        users.delete(helper.getId());
    }

    @Test
    void cannotAssignARoleAtOrAboveTheirOwn() {
        refused(403, () -> users.update(helper.getId(), patch(null, null, TestRoles.OWNER, null)));
        refused(403, () -> users.update(helper.getId(), patch(null, null, List.of(leadRole.getId()), null)));
        refused(403, () -> users.create("h-new", "password", TestRoles.OWNER));
        assertThat(users.create("h-new", "password", List.of(helperRole.getId())).getRoles()).containsExactly(helperRole);
    }

    @Test
    void cannotGrantAPermissionTheyLackByAnyRoute() {
        AdminRole power = roles.save(new AdminRole("h-power", 1002, EnumSet.of(Permission.SERVERS_POWER)));

        refused(403, () -> users.update(helper.getId(), patch(null, null, null, Map.of("servers.power", true))));
        refused(403, () -> users.update(helper.getId(), patch(null, null, List.of(power.getId()), null)));
        refused(403, () -> roleService.create("h-new", Set.of("servers.power")));
        refused(403, () -> roleService.edit(helperRole.getId(), "h-helper", Set.of("bans.manage", "servers.power")));

        // what they hold they can hand out, and taking away needs no more than rank
        users.update(helper.getId(), patch(null, null, null, Map.of("admins.manage", true, "bans.manage", false)));
        assertThat(helper.effectivePermissions()).containsExactly(Permission.ADMINS_MANAGE);
        roleService.edit(power.getId(), "h-power", Set.of());
        assertThat(power.getPermissions()).isEmpty();
    }

    /** Or they could sign in as the account and use what they weren't given. */
    @Test
    void cannotSetThePasswordOfAnAccountThatCanDoMore() {
        signIn(owner);
        users.update(helper.getId(), patch(null, null, null, Map.of("servers.power", true)));
        signIn(lead);

        refused(403, () -> users.update(helper.getId(), patch("taken-over", null, null, null)));
        // everything else about it is still theirs to manage, and without that permission so is the password
        users.update(helper.getId(), patch(null, false, null, null));
        users.update(helper.getId(), patch("new-password", null, null, Map.of()));
        assertThat(helper.effectivePermissions()).containsExactly(Permission.BANS_MANAGE);
    }

    @Test
    void nobodyChangesTheirOwnAccess() {
        for (AdminUser self : List.of(lead, owner)) {
            signIn(self);
            refused(409, () -> users.update(self.getId(), patch(null, null, List.of(helperRole.getId()), null)));
            refused(409, () -> users.update(self.getId(), patch(null, null, null, Map.of("admins.manage", false))));
            refused(409, () -> users.update(self.getId(), patch(null, false, null, null)));
            refused(409, () -> users.delete(self.getId()));
            users.update(self.getId(), patch("new-password", null, null, null)); // the password is theirs to change
        }
    }

    @Test
    void anOwnerManagesOtherOwnersButNotTheOwnerRole() {
        AdminUser second = users_asHub("h-owner-2");
        signIn(owner);

        users.update(second.getId(), patch(null, null, List.of(leadRole.getId()), null));
        assertThat(second.isOwner()).isFalse();
        refused(403, () -> roleService.edit(1L, "Boss", Set.of()));
        refused(403, () -> roleService.delete(1L));
    }

    @Test
    void cannotManageARoleAtOrAboveTheirOwn() {
        refused(403, () -> roleService.edit(leadRole.getId(), "h-lead", Set.of("admins.manage")));
        refused(403, () -> roleService.delete(leadRole.getId()));
        refused(409, () -> roleService.delete(helperRole.getId())); // below, but still assigned
        users.delete(helper.getId());
        roleService.delete(helperRole.getId());
        assertThat(roles.findByName("h-helper")).isEmpty();
    }

    @Test
    void cannotLoseAdminsManageThroughALowerRoleTheyAlsoHave() {
        AdminRole plain = roles.save(new AdminRole("h-plain", 999, Set.of()));
        AdminRole manage = roles.save(new AdminRole("h-manage", 1003, EnumSet.of(Permission.ADMINS_MANAGE)));
        AdminUser both = account("h-both", plain);
        both.setRoles(List.of(plain, manage));
        admins.save(both);
        signIn(both);

        refused(409, () -> roleService.edit(manage.getId(), "h-manage", Set.of()));
    }

    @Test
    void reordersOnlyTheRolesBelow() {
        AdminRole third = roleService.create("h-third", Set.of("bans.manage"));
        List<Long> below = new ArrayList<>(List.of(helperRole.getId(), third.getId()));
        Collections.reverse(below);

        assertThat(roleService.reorder(below)).extracting(AdminRole::getName).endsWith("h-lead", "h-third", "h-helper");
        refused(409, () -> roleService.reorder(List.of(leadRole.getId(), helperRole.getId(), third.getId())));
        refused(409, () -> roleService.reorder(List.of(third.getId())));
        refused(409, () -> roleService.reorder(List.of(third.getId(), third.getId())));
    }

    @Test
    void refusesUnknownPermissionsRolesAndTakenNames() {
        refused(400, () -> roleService.create("h-new", Set.of("servers.explode")));
        refused(400, () -> users.update(helper.getId(), patch(null, null, null, Map.of("servers.explode", true))));
        refused(400, () -> users.update(helper.getId(), patch(null, null, List.of(-1L), null)));
        refused(409, () -> roleService.create("H-HELPER", Set.of()));
    }

    private AdminUser users_asHub(String name) {
        SecurityContextHolder.clearContext();
        return users.create(name, "password", TestRoles.OWNER);
    }

    private static AdminUser account(String name, AdminRole role) {
        AdminUser user = new AdminUser(name, "x");
        user.setRoles(List.of(role));
        return user;
    }

    private static AdminUserService.Patch patch(String password, Boolean enabled, List<Long> roleIds, Map<String, Boolean> overrides) {
        return new AdminUserService.Patch(password, enabled, roleIds, overrides);
    }

    private static void signIn(AdminUser user) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(user.getUsername(), null, "ROLE_ADMIN"));
    }

    private static void refused(int status, ThrowingCallable change) {
        assertThatThrownBy(change).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(status));
    }
}
