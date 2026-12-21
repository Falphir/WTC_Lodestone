package io.github.falphir.hub.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.jayway.jsonpath.JsonPath;

import io.github.falphir.hub.TestRoles;
import io.github.falphir.hub.repository.WhitelistedPlayerRepository;
import io.github.falphir.hub.service.AdminUserService;
import io.github.falphir.hub.service.ServerService;
import io.github.falphir.hub.service.WhitelistService;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BridgeSyncTest {

    private static final String SERVER = "sync-test";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ServerService servers;

    @Autowired
    private WhitelistService whitelist;

    @Autowired
    private AdminUserService admins;

    @Autowired
    private WhitelistedPlayerRepository whitelistRows;

    @Test
    void serverReportsSetupAndWhitelistVersionUntilTheListChanges() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String admin = adminToken();

        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modVersion\":\"1.2.0\",\"minecraftVersion\":\"1.21.1\",\"loader\":\"neoforge\",\"loaderVersion\":\"21.1.231\",\"syncWhitelist\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.heartbeatIntervalSeconds").value(60))
                .andExpect(jsonPath("$.whitelistSyncIntervalSeconds").value(10));

        whitelist.importEntries(List.of(new WhitelistService.Entry("0f3a1b2c-0000-4000-8000-0000000000b1", "Alice")), "test");
        String version = mvc.perform(get("/api/bridge/whitelist").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(header().exists(BridgeController.WHITELIST_VERSION_HEADER))
                .andReturn().getResponse().getHeader(BridgeController.WHITELIST_VERSION_HEADER);

        mvc.perform(post("/api/bridge/whitelist/applied").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":\"" + version + "\"}"))
                .andExpect(status().isOk());

        assertThat(serverView(admin, "$.mod.version")).isEqualTo("1.2.0");
        assertThat(serverView(admin, "$.mod.loader")).isEqualTo("neoforge");
        assertThat(serverView(admin, "$.whitelist.enabled")).isEqualTo(true);
        assertThat(serverView(admin, "$.whitelist.current")).isEqualTo(true);
        assertThat(serverView(admin, "$.status")).isEqualTo("ONLINE");

        whitelist.importEntries(List.of(new WhitelistService.Entry("0f3a1b2c-0000-4000-8000-0000000000b2", "Bob")), "test");
        assertThat(serverView(admin, "$.whitelist.current")).isEqualTo(false);
    }

    @Test
    void whitelistStaysVisibleAsEmptyOnceItHasEverBeenPopulated() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER + "-empty", "Sync Test Empty", null).token();
        String uuid = "0f3a1b2c-0000-4000-8000-0000000000c1";

        whitelistRows.deleteAllInBatch();

        whitelist.importEntries(List.of(new WhitelistService.Entry(uuid, "Carl")), "test");
        mvc.perform(get("/api/bridge/whitelist").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        whitelist.remove(uuid);

        mvc.perform(get("/api/bridge/whitelist").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(header().exists(BridgeController.WHITELIST_VERSION_HEADER))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void kickMessageSetOnTheDashboardReachesServersUntilCleared() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String admin = adminToken();
        String heartbeat = "{\"playerCount\":0,\"maxPlayers\":20,\"tps\":20,\"msptAvg\":5,\"memoryUsedMb\":1,\"memoryMaxMb\":2}";

        mvc.perform(put("/api/admin/whitelist/kick-message").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"  Not whitelisted.\\nApply on Discord.  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Not whitelisted.\nApply on Discord."));

        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer))
                .andExpect(jsonPath("$.whitelistMessage").value("Not whitelisted.\nApply on Discord."));
        mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(heartbeat))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.whitelistMessage").value("Not whitelisted.\nApply on Discord."));

        // blank hands each server back to its own config
        mvc.perform(put("/api/admin/whitelist/kick-message").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"   \"}"))
                .andExpect(jsonPath("$.message").value(""));
        mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(heartbeat))
                .andExpect(jsonPath("$.whitelistMessage").value(""));
    }

    @Test
    void aServersNetworkMotdReachesItFilledInFromItsListing() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String admin = adminToken();
        String heartbeat = "{\"playerCount\":0,\"maxPlayers\":20,\"tps\":20,\"msptAvg\":5,\"memoryUsedMb\":1,\"memoryMaxMb\":2}";

        // none picked yet: the server keeps its own
        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer)).andExpect(jsonPath("$.motd").doesNotExist());

        String created = mvc.perform(post("/api/admin/motds").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"bridge-test-motd\",\"text\":\"§6WTC NETWORK\\\\n§2{modpack} §8| §7v{version}\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int motdId = JsonPath.read(created, "$.id");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/admin/servers/" + SERVER)
                        .header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modpack\":\"Greg-E\",\"modpackVersion\":\"0.6.4a\",\"motdTemplateId\":" + motdId + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motd.templateId").value(motdId))
                .andExpect(jsonPath("$.motd.rendered").value("§6WTC NETWORK\n§2Greg-E §8| §7v0.6.4a"));

        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer))
                .andExpect(jsonPath("$.motd").value("§6WTC NETWORK\n§2Greg-E §8| §7v0.6.4a"));
        mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(heartbeat))
                .andExpect(jsonPath("$.motd").value("§6WTC NETWORK\n§2Greg-E §8| §7v0.6.4a"));

        // in use, so it can't go
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/admin/motds/" + motdId)
                        .header("Authorization", admin))
                .andExpect(status().isConflict());

        // 0 hands the server back its own MOTD
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/admin/servers/" + SERVER)
                        .header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content("{\"motdTemplateId\":0}"))
                .andExpect(jsonPath("$.motd.templateId").doesNotExist());
        mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(heartbeat))
                .andExpect(jsonPath("$.motd").doesNotExist());
    }

    @Test
    void aCodeFromTheKickScreenLinksAndWhitelistsTheAccountOnce() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String admin = adminToken();
        String first = "0f3a1b2c-0000-4000-8000-0000000000d1";
        String second = "0f3a1b2c-0000-4000-8000-0000000000d2";

        offerCode(bearer, "100002", first, "LinkTester");
        claimCode(admin, "100002", "900000000000000001")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uuid").value(first))
                .andExpect(jsonPath("$.linkedDiscordId").value("900000000000000001"));
        claimCode(admin, "100002", "900000000000000001").andExpect(status().isNotFound()); // single use

        // someone else can't take an account that's already linked
        offerCode(bearer, "100003", first, "LinkTester");
        claimCode(admin, "100003", "900000000000000002").andExpect(status().isConflict());

        // switching to another account drops the old one from the whitelist
        offerCode(bearer, "100004", second, "LinkTester2");
        claimCode(admin, "100004", "900000000000000001").andExpect(jsonPath("$.uuid").value(second));
        assertThat(whitelistRows.existsById(first)).isFalse();
    }

    @Test
    void tooManyWrongCodesFromOneDiscordAccountAreRefused() throws Exception {
        String admin = adminToken();
        String guesser = "900000000000000099";
        for (int i = 0; i < 5; i++) {
            claimCode(admin, String.format("%06d", 999000 + i), guesser).andExpect(status().isNotFound());
        }
        claimCode(admin, "999999", guesser).andExpect(status().isTooManyRequests());
    }

    private void offerCode(String bearer, String code, String uuid, String name) throws Exception {
        mvc.perform(post("/api/bridge/link-code").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"uuid\":\"" + uuid + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isOk());
    }

    private ResultActions claimCode(String admin, String code, String discordId) throws Exception {
        return mvc.perform(post("/api/admin/whitelist/link-code").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\",\"discordId\":\"" + discordId + "\"}"));
    }

    @Test
    void olderModsCanStillCheckInWithoutABody() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer)).andExpect(status().isOk());
    }

    @Test
    void helloWithoutCapabilitiesMeansTheV1Set() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modVersion\":\"1.0.0\",\"loader\":\"neoforge\"}"))
                .andExpect(status().isOk());
        assertThat(serverView(adminToken(), "$.mod.capabilities")).isEqualTo(List.of("whitelist", "bans", "motd", "linkCodes"));
    }

    @Test
    void helloKeepsCapabilitiesAndLoadersItDoesNotKnow() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loader\":\"fabric\",\"capabilities\":[\"whitelist\",\"somethingNew\"]}"))
                .andExpect(status().isOk());
        String admin = adminToken();
        assertThat(serverView(admin, "$.mod.capabilities")).isEqualTo(List.of("whitelist", "somethingNew"));
        assertThat(serverView(admin, "$.mod.loader")).isEqualTo("fabric");
    }

    @Test
    void motdIsNotSentToAServerThatCannotApplyIt() throws Exception {
        String bearer = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String admin = adminToken();
        String created = mvc.perform(post("/api/admin/motds").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"bridge-test-no-motd\",\"text\":\"§6WTC NETWORK\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int motdId = JsonPath.read(created, "$.id");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/admin/servers/" + SERVER)
                        .header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content("{\"motdTemplateId\":" + motdId + "}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/bridge/hello").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capabilities\":[\"whitelist\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motd").doesNotExist());
        mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"playerCount\":0,\"maxPlayers\":20,\"tps\":20,\"msptAvg\":5,\"memoryUsedMb\":1,\"memoryMaxMb\":2}"))
                .andExpect(jsonPath("$.motd").doesNotExist());
    }

    @Test
    void maintenanceReachesOnlyAModThatCanRefuseLogins() throws Exception {
        String admin = adminToken();
        mvc.perform(delete("/api/admin/maintenance").header("Authorization", admin)); // a dev database's may be on
        String able = "Bearer " + servers.register(SERVER, "Sync Test", null).token();
        String older = "Bearer " + servers.register(SERVER + "-old", "Sync Test Old", null).token();
        hello(able, "{\"capabilities\":[\"maintenance\"]}").andExpect(jsonPath("$.maintenance").doesNotExist());
        hello(older, "{\"capabilities\":[\"whitelist\"]}");

        mvc.perform(put("/api/admin/servers/" + SERVER + "/maintenance").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"message\":\"Back soon\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Back soon"));
        mvc.perform(put("/api/admin/maintenance").header("Authorization", admin))
                .andExpect(status().isOk());

        hello(able, "{\"capabilities\":[\"maintenance\"]}").andExpect(jsonPath("$.maintenance").value(org.hamcrest.Matchers.containsString("Back soon")));
        heartbeat(able).andExpect(jsonPath("$.maintenance").value(org.hamcrest.Matchers.containsString("Back soon")));
        hello(older, "{\"capabilities\":[\"whitelist\"]}").andExpect(jsonPath("$.maintenance").doesNotExist());
        heartbeat(older).andExpect(jsonPath("$.maintenance").doesNotExist());
        assertThat(serverView(admin, "$.status")).isEqualTo("MAINTENANCE");
        assertThat(serverView(admin, "$.maintenance.own.message")).isEqualTo("Back soon");
        assertThat(serverView(admin, "$.maintenance.network")).isEqualTo(true);

        mvc.perform(delete("/api/admin/servers/" + SERVER + "/maintenance").header("Authorization", admin))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/admin/maintenance").header("Authorization", admin))
                .andExpect(status().isNoContent());
        heartbeat(able).andExpect(jsonPath("$.maintenance").doesNotExist());
        assertThat(serverView(admin, "$.status")).isEqualTo("ONLINE");

        // a planned start: the poll counts it down, and cancelling it clears that
        String soon = java.time.Instant.now().plusSeconds(120).toString();
        mvc.perform(put("/api/admin/servers/" + SERVER + "/maintenance").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startsAt\":\"" + soon + "\"}"))
                .andExpect(status().isOk());
        assertThat(serverView(admin, "$.maintenance.own.upcoming")).isEqualTo(true);
        mvc.perform(get("/api/bridge/maintenance").header("Authorization", able))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maintenance").doesNotExist())
                .andExpect(jsonPath("$.upcomingMaintenance").value(org.hamcrest.Matchers.containsString("Sync Test")))
                .andExpect(jsonPath("$.maintenanceStartsInSeconds").value(org.hamcrest.Matchers.greaterThan(100)));
        mvc.perform(delete("/api/admin/servers/" + SERVER + "/maintenance").header("Authorization", admin))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/bridge/maintenance").header("Authorization", able))
                .andExpect(jsonPath("$.upcomingMaintenance").doesNotExist());

        // from in game: the server's own, answered as the poll is
        mvc.perform(put("/api/bridge/maintenance").header("Authorization", able).header("X-Lodestone-On-Behalf-Of", "Steve")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startsInSeconds\":300,\"message\":\"Updating\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upcomingMaintenance").value(org.hamcrest.Matchers.containsString("Updating")))
                .andExpect(jsonPath("$.maintenanceStartsInSeconds").value(org.hamcrest.Matchers.greaterThan(290)));
        mvc.perform(put("/api/bridge/maintenance").header("Authorization", able)
                        .contentType(MediaType.APPLICATION_JSON).content("{}")) // now, instead
                .andExpect(jsonPath("$.maintenance").value(org.hamcrest.Matchers.containsString("Sync Test is under maintenance")))
                .andExpect(jsonPath("$.upcomingMaintenance").doesNotExist());
        mvc.perform(delete("/api/bridge/maintenance").header("Authorization", able))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maintenance").doesNotExist());
        mvc.perform(put("/api/bridge/maintenance").header("Authorization", able)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"startsInSeconds\":999999}"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions hello(String bearer, String body) throws Exception {
        return mvc.perform(post("/api/bridge/hello").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
    }

    private ResultActions heartbeat(String bearer) throws Exception {
        return mvc.perform(post("/api/bridge/heartbeat").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"playerCount\":0,\"maxPlayers\":20,\"tps\":20,\"msptAvg\":5,\"memoryUsedMb\":1,\"memoryMaxMb\":2}"))
                .andExpect(status().isOk());
    }

    @Test
    void queryTokenOnlyWorksForTheLiveSocket() throws Exception {
        String token = adminToken().substring("Bearer ".length());
        mvc.perform(get("/api/admin/servers").param("access_token", token)).andExpect(status().isUnauthorized());
        // past security; MockMvc can't upgrade to a WebSocket, so the handler itself answers with a client error
        int live = mvc.perform(get("/api/admin/live").param("access_token", token)).andReturn().getResponse().getStatus();
        assertThat(live).isNotIn(401, 403);
        mvc.perform(get("/api/admin/live")).andExpect(status().isUnauthorized());
    }

    private String adminToken() throws Exception {
        admins.create("sync-tester", "sync-tester-password", TestRoles.OWNER);
        String body = mvc.perform(post("/api/auth/token").with(httpBasic("sync-tester", "sync-tester-password")))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.token");
    }

    private Object serverView(String admin, String path) throws Exception {
        String body = mvc.perform(get("/api/admin/servers").header("Authorization", admin))
                .andReturn().getResponse().getContentAsString();
        // a filter always yields a list: e.g. $[?(@.id == 'sync-test')].mod.version -> ["1.2.0"]
        List<Object> matches = JsonPath.read(body, "$[?(@.id == '" + SERVER + "')]" + path.substring(1));
        return matches.get(0);
    }
}
