package io.github.falphir.hub.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** Refreshing any dashboard page, or opening a link to it, gets the dashboard without signing in first. */
@SpringBootTest
@AutoConfigureMockMvc
class DashboardPagesTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void everyPageInTheSidebarIsServed() throws Exception {
        String nav = Files.readString(Path.of("src/main/frontend/src/nav.js"));
        List<String> pages = Pattern.compile("path: '([^']+)'").matcher(nav).results().map(m -> m.group(1)).toList();
        assertThat(pages).contains("servers", "admins");

        for (String page : pages) {
            mvc.perform(get("/" + page)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        }
        mvc.perform(get("/servers/genesis/details")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void theApiIsStillClosed() throws Exception {
        mvc.perform(get("/api/admin/servers")).andExpect(status().isUnauthorized());
    }
}
