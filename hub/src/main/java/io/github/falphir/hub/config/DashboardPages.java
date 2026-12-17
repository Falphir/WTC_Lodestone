package io.github.falphir.hub.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * The dashboard is one HTML file that picks its page from the address, so refreshing or opening
 * /servers/genesis has to answer with that file. A page added to the frontend's nav.js goes here too.
 */
@Configuration
public class DashboardPages implements WebMvcConfigurer {

    /** Public like "/" is: it's only the app's shell, and everything it shows comes from /api/admin. */
    static final String[] PATHS = {
            "/servers/**", "/whitelist/**", "/bans/**", "/applications/**", "/admins/**", "/history/**", "/config/**",
    };

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String path : PATHS) registry.addViewController(path).setViewName("forward:/index.html");
    }
}
