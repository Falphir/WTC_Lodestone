package io.github.falphir.hub.controller;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.github.falphir.hub.controller.AdminServerController.MaintenanceView;
import io.github.falphir.hub.service.MaintenanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

/** Maintenance for one server or the whole network. Operational, like power, so it takes the same permission. */
@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin", description = "Staff-only management endpoints")
@SecurityRequirement(name = "adminLogin")
@SecurityRequirement(name = "adminToken")
public class AdminMaintenanceController {

    private static final String WHAT_IT_DOES = "Only its ops can join: the mod refuses everyone else with the message, "
            + "and kicks them if they're on. Its status reads MAINTENANCE, and the server list shows a maintenance MOTD. "
            + "With startsAt ahead it's upcoming until then, and servers count their players down to it. "
            + "Sent again while on, it changes the message and end time; while upcoming, the start time too.";

    private final MaintenanceService maintenance;

    public AdminMaintenanceController(MaintenanceService maintenance) {
        this.maintenance = maintenance;
    }

    @PutMapping("/servers/{id}/maintenance")
    @PreAuthorize("hasAuthority('servers.power')")
    @Operation(summary = "Put a server into maintenance", description = WHAT_IT_DOES)
    public MaintenanceView startServer(@PathVariable String id, @Valid @RequestBody(required = false) MaintenanceRequest request) {
        return start(id, request);
    }

    @DeleteMapping("/servers/{id}/maintenance")
    @PreAuthorize("hasAuthority('servers.power')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "End or cancel a server's maintenance", description = "The network's maintenance, if on, still covers it.")
    public void endServer(@PathVariable String id) {
        maintenance.end(id);
    }

    @PutMapping("/maintenance")
    @PreAuthorize("hasAuthority('servers.power')")
    @Operation(summary = "Put the whole network into maintenance",
            description = "Every server, as if each were put into maintenance. " + WHAT_IT_DOES)
    public MaintenanceView startNetwork(@Valid @RequestBody(required = false) MaintenanceRequest request) {
        return start(null, request);
    }

    @DeleteMapping("/maintenance")
    @PreAuthorize("hasAuthority('servers.power')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "End or cancel the network's maintenance", description = "Servers in maintenance of their own stay in it.")
    public void endNetwork() {
        maintenance.end(null);
    }

    private MaintenanceView start(String serverId, MaintenanceRequest request) {
        MaintenanceRequest r = request != null ? request : new MaintenanceRequest(null, null, null);
        return MaintenanceView.of(maintenance.start(serverId, r.message(), r.until(), r.startsAt()));
    }

    public record MaintenanceRequest(
            @Schema(description = "Shown to refused and kicked players under the server's name, with & color codes; optional")
            @Size(max = 500) String message,
            @Schema(description = "When it ends by itself; omit to keep it on until someone ends it. Must be after it starts")
            Instant until,
            @Schema(description = "When it starts; omit to start now. Until then servers count their players down to it")
            Instant startsAt) {}
}
