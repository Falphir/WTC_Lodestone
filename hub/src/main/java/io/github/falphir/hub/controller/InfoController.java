package io.github.falphir.hub.controller;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.falphir.hub.controller.AdminServerController.MaintenanceView;
import io.github.falphir.hub.service.MaintenanceService;
import io.github.falphir.hub.service.ServerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api")
@Tag(name = "Info", description = "General information about the hub")
public class InfoController {

    private final String appName;
    private final ServerService servers;
    private final MaintenanceService maintenance;

    public InfoController(@Value("${spring.application.name}") String appName, ServerService servers,
            MaintenanceService maintenance) {
        this.maintenance = maintenance;
        this.appName = appName;
        this.servers = servers;
    }

    @GetMapping("/info")
    @Operation(summary = "Basic hub information",
            description = "Public endpoint returning the hub's name, status, current server time and the heartbeat "
                    + "timing the dashboard uses to draw gaps, every status a server can have, and the network's maintenance (null when it isn't on).")
    public InfoResponse info() {
        return new InfoResponse(appName, "online", Instant.now(), servers.heartbeatInterval().toSeconds(),
                servers.offlineAfter().toSeconds(), ServerService.LAGGING_BELOW_TPS,
                Arrays.stream(ServerService.ServerStatus.values()).map(Enum::name).toList(),
                MaintenanceView.of(maintenance.network()));
    }

    public record InfoResponse(String name, String status, Instant serverTime, long heartbeatIntervalSeconds,
            long offlineAfterSeconds, double laggingBelowTps, List<String> statuses, MaintenanceView maintenance) {}
}