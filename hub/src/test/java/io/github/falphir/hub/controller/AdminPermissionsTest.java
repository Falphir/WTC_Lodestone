package io.github.falphir.hub.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;

/** What an account may do, and that a token follows its account rather than remembering it. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminPermissionsTest {

    private static final String PASSWORD = "perm-tester-password";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminUserRepository admins;

    @Autowired
    private AdminRoleRepository roles;

    @Autowired
    private PasswordEncoder encoder;

    @Test
    void overridesAddToAndTakeFromWhatTheRolesGive() {
        AdminUser user = new AdminUser("x", "x");
        user.setRoles(List.of(
                new AdminRole("A", 5, EnumSet.of(Permission.SERVERS_VIEW, Permission.BANS_MANAGE)),
                new AdminRole("B", 6, EnumSet.of(Permission.BANS_MANAGE, Permission.AUDIT_VIEW))));
        user.setOverrides(Map.of(Permission.MOTD_MANAGE, true, Permission.BANS_MANAGE, false));

        // a revoke wins even though both roles have it
        assertThat(user.effectivePermissions())
                .containsExactlyInAnyOrder(Permission.SERVERS_VIEW, Permission.AUDIT_VIEW, Permission.MOTD_MANAGE);
        assertThat(new AdminUser("x", "x").effectivePermissions()).isEmpty();
    }

    @Test
    void anOwnerHasEverythingWhateverTheOverrides() {
        AdminUser owner = account("perm-owner", roles.findByOwnerTrue());
        owner.setOverrides(Map.of(Permission.ADMINS_MANAGE, false));

        assertThat(owner.effectivePermissions()).containsExactlyInAnyOrder(Permission.values());
    }

    @Test
    void aPermissionChangeAppliesToATokenAlreadyIssued() throws Exception {
        AdminUser user = account("perm-tester", new AdminRole("perm-role", 50, EnumSet.of(Permission.BANS_MANAGE)));
        String bearer = token("perm-tester");
        mvc.perform(get("/api/admin/me").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("perm-tester"))
                .andExpect(jsonPath("$.owner").value(false))
                .andExpect(jsonPath("$.permissions", contains("bans.manage")));

        user.setOverrides(Map.of(Permission.BANS_MANAGE, false, Permission.AUDIT_VIEW, true));
        admins.saveAndFlush(user);

        mvc.perform(get("/api/admin/me").header("Authorization", bearer))
                .andExpect(jsonPath("$.permissions", contains("audit.view")));
    }

    @Test
    void aTokenStopsWorkingOnceItsAccountIsDisabledOrDeleted() throws Exception {
        AdminUser user = account("perm-tester", roles.findByOwnerTrue());
        String bearer = token("perm-tester");

        user.setEnabled(false);
        admins.saveAndFlush(user);
        mvc.perform(get("/api/admin/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());

        user.setEnabled(true);
        admins.saveAndFlush(user);
        mvc.perform(get("/api/admin/me").header("Authorization", bearer)).andExpect(status().isOk());

        admins.delete(user);
        admins.flush();
        mvc.perform(get("/api/admin/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
    }

    @Test
    void anyoneCanChangeTheirOwnPassword() throws Exception {
        admins.saveAndFlush(new AdminUser("perm-tester", encoder.encode(PASSWORD))); // no role at all

        mvc.perform(put("/api/admin/me/password").header("Authorization", token("perm-tester"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"a-new-password\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(post("/api/auth/token").with(httpBasic("perm-tester", "a-new-password"))).andExpect(status().isOk());
    }

    private AdminUser account(String username, AdminRole role) {
        if (role.getId() == null) roles.save(role);
        AdminUser user = new AdminUser(username, encoder.encode(PASSWORD));
        user.setRoles(List.of(role));
        return admins.saveAndFlush(user);
    }

    private String token(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/token").with(httpBasic(username, PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.token");
    }
}
