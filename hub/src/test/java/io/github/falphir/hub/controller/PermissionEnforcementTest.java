package io.github.falphir.hub.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import io.github.falphir.hub.entity.AdminRole;
import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminRoleRepository;
import io.github.falphir.hub.repository.AdminUserRepository;
import io.github.falphir.hub.service.MojangProfiles;

/** Every admin endpoint asks for a permission, and that permission is what opens it. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PermissionEnforcementTest {

    private static final String PASSWORD = "enforce-password";
    private static final String NOBODY = "00000000-0000-4000-8000-000000000000";

    /** The Bot role as V24 seeds it. Built here, since a dev database's own may have been edited. */
    private static final Set<Permission> BOT = EnumSet.of(Permission.SERVERS_VIEW, Permission.WHITELIST_MANAGE,
            Permission.BANS_MANAGE, Permission.APPLICATIONS_REVIEW, Permission.DISCORD_MANAGE);

    @MockitoBean
    private MojangProfiles mojang;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AdminUserRepository admins;

    @Autowired
    private AdminRoleRepository roles;

    @Autowired
    private PasswordEncoder encoder;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping endpoints;

    @BeforeEach
    void noMojang() {
        org.mockito.Mockito.when(mojang.lookup(org.mockito.ArgumentMatchers.anyString())).thenReturn(Optional.empty());
    }

    /** What keeps a new endpoint from shipping open to every admin, or behind a permission nobody can have. */
    @Test
    void everyAdminEndpointNamesPermissionsThatExist() {
        Pattern key = Pattern.compile("'([^']+)'");
        Set<String> used = new TreeSet<>();
        Set<String> unguarded = new TreeSet<>();
        endpoints.getHandlerMethods().forEach((mapping, handler) -> {
            if (mapping.getPatternValues().stream().noneMatch(path -> path.startsWith("/api/admin"))) return;
            PreAuthorize rule = AnnotatedElementUtils.findMergedAnnotation(handler.getMethod(), PreAuthorize.class);
            if (rule == null) rule = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), PreAuthorize.class);
            if (rule == null) {
                unguarded.add(mapping.toString());
            } else if (!rule.value().equals("hasRole('ADMIN')")) { // the account's own endpoints
                Matcher keys = key.matcher(rule.value());
                while (keys.find()) used.add(keys.group(1));
            }
        });

        assertThat(unguarded).isEmpty();
        assertThat(used).isEqualTo(Arrays.stream(Permission.values()).map(Permission::key)
                .collect(Collectors.toCollection(TreeSet::new)));
    }

    @ParameterizedTest
    @EnumSource(Permission.class)
    void eachPermissionOpensItsEndpointAndNothingElseDoes(Permission permission) throws Exception {
        account("enforce-only", EnumSet.of(permission));
        account("enforce-all-but", EnumSet.complementOf(EnumSet.of(permission)));

        // let in, then 404 since the target is made up, or 503 for power with no PufferPanel set up
        assertThat(status(request(permission), "enforce-only")).isIn(200, 204, 404, 503);
        assertThat(status(request(permission), "enforce-all-but")).isEqualTo(403);
    }

    @Test
    void theBotRoleCoversEveryCallTheBotMakesAndNoMore() throws Exception {
        account("enforce-bot", BOT);
        account("enforce-none", Set.of());
        String player = "/api/admin/whitelist";
        String app = "/api/admin/discord/applications";
        // discord/src/hub.js, in its order
        List<Supplier<MockHttpServletRequestBuilder>> calls = List.of(
                () -> json(post(player), "{\"name\":\"Nobody\"}"),
                () -> get("/api/admin/bans"),
                () -> json(post("/api/admin/bans"), "{\"name\":\"Nobody\"}"),
                () -> delete("/api/admin/bans/" + NOBODY),
                () -> delete(player + "/" + NOBODY),
                () -> get("/api/admin/discord/config"),
                () -> json(patch("/api/admin/discord/config"), "{}"),
                () -> get("/api/admin/servers"),
                () -> get("/api/admin/mojang/Nobody"),
                () -> get(player + "/" + NOBODY),
                () -> get(player + "/by-discord/1"),
                () -> get(player + "/by-name/Nobody"),
                () -> json(post(player + "/link-code"), "{\"code\":\"000000\",\"discordId\":\"1\"}"),
                () -> get(app + "/1"),
                () -> get(app + "?status=pending"),
                () -> json(put(app + "/1/pending"), "{\"messageId\":\"1\"}"),
                () -> json(put(app + "/1/decision"), "{\"status\":\"approved\"}"),
                () -> get(app + "/unapplied"),
                () -> put(app + "/1/applied"),
                () -> delete(app + "/1"));

        for (int i = 0; i < calls.size(); i++) {
            // refused without the role, so it's the permission that's being tested and not a bad request
            assertThat(status(calls.get(i).get(), "enforce-none")).as("call %d without the role", i).isEqualTo(403);
            assertThat(status(calls.get(i).get(), "enforce-bot")).as("call %d with it", i).isNotIn(400, 401, 403, 500);
        }
        assertThat(status(request(Permission.SERVERS_POWER), "enforce-bot")).isEqualTo(403);
        assertThat(status(request(Permission.ADMINS_MANAGE), "enforce-bot")).isEqualTo(403);
        assertThat(status(get("/api/admin/me"), "enforce-none")).isEqualTo(200);
    }

    private static MockHttpServletRequestBuilder request(Permission permission) {
        return switch (permission) {
            case SERVERS_VIEW -> get("/api/admin/servers");
            case SERVERS_EDIT -> post("/api/admin/servers/no-such-server/reset-token");
            case SERVERS_CREATE -> get("/api/admin/curseforge");
            case SERVERS_POWER -> post("/api/admin/servers/no-such-server/power/kill");
            case SERVERS_DELETE -> delete("/api/admin/servers/no-such-server");
            case WHITELIST_MANAGE -> get("/api/admin/whitelist");
            case BANS_MANAGE -> get("/api/admin/bans");
            case APPLICATIONS_REVIEW -> get("/api/admin/discord/applications");
            case DISCORD_MANAGE -> get("/api/admin/discord/config");
            case MOTD_MANAGE -> delete("/api/admin/motds/-1");
            case AUDIT_VIEW -> get("/api/admin/audit");
            case ADMINS_MANAGE -> get("/api/admin/roles");
        };
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private int status(MockHttpServletRequestBuilder request, String username) throws Exception {
        return mvc.perform(request.with(httpBasic(username, PASSWORD))).andReturn().getResponse().getStatus();
    }

    private void account(String username, Set<Permission> permissions) {
        AdminUser user = new AdminUser(username, encoder.encode(PASSWORD));
        user.setRoles(List.of(roles.save(new AdminRole(username, 1000, permissions))));
        admins.saveAndFlush(user);
    }
}
