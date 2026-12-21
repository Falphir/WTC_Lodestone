package io.github.falphir.hub.controller;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import io.github.falphir.hub.entity.GameServer;
import io.github.falphir.hub.entity.Maintenance;
import io.github.falphir.hub.entity.ServerHeartbeat;
import io.github.falphir.hub.service.BanService;
import io.github.falphir.hub.service.MaintenanceService;
import io.github.falphir.hub.service.ModpackSetup;
import io.github.falphir.hub.service.MotdService;
import io.github.falphir.hub.service.ServerService;
import io.github.falphir.hub.service.WhitelistService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;

@RestController
@RequestMapping("/api/admin/servers")
@Tag(name = "Admin", description = "Staff-only management endpoints")
@SecurityRequirement(name = "adminLogin")
@SecurityRequirement(name = "adminToken")
public class AdminServerController {

    private final ServerService serverService;
    private final WhitelistService whitelistService;
    private final BanService banService;
    private final ModpackSetup modpackSetup;
    private final MotdService motds;
    private final MaintenanceService maintenance;

    public AdminServerController(ServerService serverService, WhitelistService whitelistService, BanService banService,
            ModpackSetup modpackSetup, MotdService motds, MaintenanceService maintenance) {
        this.maintenance = maintenance;
        this.banService = banService;
        this.modpackSetup = modpackSetup;
        this.motds = motds;
        this.serverService = serverService;
        this.whitelistService = whitelistService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('servers.view')")
    @Operation(summary = "List servers", description = "All registered servers, each with its most recent heartbeat (null if none yet).")
    public List<ServerView> list() {
        String whitelistVersion = whitelistService.version();
        String banVersion = banService.version();
        return serverService.listServers().stream().map(s -> toView(s, whitelistVersion, banVersion)).toList();
    }

    private ServerView toView(GameServer s, String whitelistVersion, String banVersion) {
        ServerHeartbeat latest = serverService.latestHeartbeat(s.getId()).orElse(null);
        return new ServerView(s.getId(), s.getName(), s.isEnabled(), s.getCreatedAt(), s.getLastSeen(),
                serverService.status(s, latest), latest == null ? null : HeartbeatView.from(latest),
                new ModView(s.getModVersion(), s.getMinecraftVersion(), s.getLoader(), s.getLoaderVersion(), s.getCapabilities()),
                new WhitelistSyncView(s.getSyncWhitelist(), s.getWhitelistSyncedAt(),
                        s.getWhitelistVersion() != null && s.getWhitelistVersion().equals(whitelistVersion),
                        s.getEnforceWhitelist()),
                new BanSyncView(s.getSyncBans(), s.getBansSyncedAt(),
                        s.getBanVersion() != null && s.getBanVersion().equals(banVersion)),
                ListingView.from(s),
                serverService.onlinePlayers(s),
                s.getPufferpanelId(),
                modpackSetup.progressOf(s.getPufferpanelId()),
                new MotdView(s.getMotdTemplateId(), motds.renderFor(s)),
                new ServerMaintenanceView(MaintenanceView.of(s.getMaintenance()), maintenance.network().isActive()));
    }

    /**
     * @param templateId the network MOTD it shows, null when it keeps its own
     * @param rendered   that MOTD with this server's listing filled in, as servers are sent it; null when it
     *                   has none, or the MOTD needs a listing value this server doesn't have yet
     */
    public record MotdView(Long templateId, String rendered) {}

    public record ServerView(String id, String name, boolean enabled, Instant createdAt, Instant lastSeen,
            @Schema(description = "Decided by the hub from the last heartbeat") ServerService.ServerStatus status,
            HeartbeatView latest, ModView mod, WhitelistSyncView whitelist, BanSyncView bans, ListingView listing,
            @Schema(description = "Who was on at the last heartbeat; empty for a server that isn't up, and after a hub restart until its next heartbeat")
            List<ServerService.OnlinePlayer> online,
            @Schema(description = "PufferPanel server this runs as, null when not linked") String pufferpanelId,
            @Schema(description = "How putting a CurseForge modpack on it is going, when it was created with one; null otherwise, and after a hub restart")
            ModpackSetup.Progress modpackSetup,
            MotdView motd,
            ServerMaintenanceView maintenance) {}

    /**
     * @param own     its own maintenance, on or upcoming; null when neither
     * @param network whether the network's maintenance covers it as well (on now, not just upcoming), as it does every server
     */
    public record ServerMaintenanceView(MaintenanceView own, boolean network) {}

    /**
     * @param since    when it started, or with {@code upcoming} when it starts
     * @param until    null: until someone ends it
     * @param message  null: none beyond the server's name and when it's back
     * @param upcoming it starts at {@code since}, still ahead; servers count their players down to it
     */
    public record MaintenanceView(Instant since, Instant until, String message, boolean upcoming) {
        /** Null when it's neither on nor upcoming. */
        public static MaintenanceView of(Maintenance m) {
            return m.isActive() || m.isUpcoming() ? new MaintenanceView(m.getSince(), m.getUntil(), m.getMessage(), m.isUpcoming()) : null;
        }
    }

    /**
     * What players are shown for this server, and whether they're shown it at all. Blank until an
     * admin fills it in; `published` is what the Discord bot's /serverinfo filters on.
     */
    public record ListingView(boolean published, String publicAddress, String modpack, String modpackUrl,
            @Schema(description = "The modpack's own version, not any of the versions the mod reports")
            String modpackVersion,
            @Schema(description = "Launcher players should install it with", example = "CurseForge") String launcher,
            @Schema(description = "The modpack's image, used as the thumbnail wherever the listing is shown")
            String iconUrl) {
        static ListingView from(GameServer s) {
            return new ListingView(s.isPublished(), s.getPublicAddress(), s.getModpack(), s.getModpackUrl(),
                    s.getModpackVersion(), s.getLauncher(), s.getIconUrl());
        }
    }

    /** What the mod reported on its last check-in; all null until it has checked in with a mod that reports them. */
    public record ModView(String version, String minecraftVersion, String loader, String loaderVersion,
            @Schema(description = "What its mod build supports; the 1.0 set (whitelist, bans, motd, linkCodes) for a mod that never said. Never null")
            List<String> capabilities) {}

    /**
     * @param enabled  the server's syncWhitelist setting, null until reported
     * @param syncedAt when it last applied a whitelist from the hub
     * @param current  whether what it applied is the hub's current whitelist
     * @param enforced the server's own enforce-whitelist setting, null until reported. False while
     *                 {@code enabled} is true means removals reach the server but never kick anyone.
     */
    public record WhitelistSyncView(Boolean enabled, Instant syncedAt, boolean current, Boolean enforced) {}

    /**
     * @param enabled  the server's syncBans setting, null until reported
     * @param syncedAt when it last applied a ban list from the hub
     * @param current  whether what it applied is the hub's current ban list
     */
    public record BanSyncView(Boolean enabled, Instant syncedAt, boolean current) {}

    @PostMapping
    @PreAuthorize("hasAuthority('servers.create')")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Register a game server",
            description = "Creates a server and returns its token. The token is shown only once. The public "
                    + "listing fields are optional here and can be filled in later; a new server is never "
                    + "published until an admin says so.")
    public ServerService.RegisteredServer register(@Valid @RequestBody RegisterServerRequest request) {
        return serverService.register(request.id(), request.name(), new ServerService.Patch(null, null,
                request.publicAddress(), request.modpack(), request.modpackUrl(), request.modpackVersion(),
                request.launcher(), request.iconUrl(), null, request.pufferpanelId()));
    }

    public record RegisterServerRequest(
            @Schema(description = "Unique server id, also used as serverId in the mod config", example = "exampleserver")
            @NotBlank @Pattern(regexp = "[a-z0-9_-]{1,64}", message = "lowercase letters, numbers, _ and - only") String id,

            @Schema(description = "Display name shown on the dashboard and in Discord", example = "Example Server")
            @NotBlank @Size(max = 100) String name,

            @Schema(description = "Address players connect to", example = "play.example.com:25565")
            @Size(max = 100) String publicAddress,

            @Schema(description = "Modpack name", example = "All The Mods 10") @Size(max = 100) String modpack,

            @Schema(description = "Where players download the modpack") @Size(max = 300) String modpackUrl,

            @Schema(description = "The modpack's own version", example = "0.7.1") @Size(max = 32) String modpackVersion,

            @Schema(description = "Launcher players should install it with", example = "CurseForge")
            @Size(max = 32) String launcher,

            @Schema(description = "The modpack's image") @Size(max = 300) String iconUrl,

            @Schema(description = "PufferPanel server this runs as (its 8-character id), checked against the panel; omit to leave it unlinked")
            @Pattern(regexp = "[A-Za-z0-9]{0,8}", message = "not a PufferPanel server id") String pufferpanelId) {}

    @PatchMapping("/{id}")
    @PreAuthorize("hasAuthority('servers.edit')")
    @Operation(summary = "Edit a server",
            description = "Only non-null fields are changed, so a lone `published` publishes or hides a server. "
                    + "Changing the id also needs a matching update to serverId in that server's mod config.")
    public ServerView edit(@PathVariable String id, @Valid @RequestBody EditServerRequest request) {
        return toView(serverService.edit(id, new ServerService.Patch(request.id(), request.name(),
                request.publicAddress(), request.modpack(), request.modpackUrl(), request.modpackVersion(),
                request.launcher(), request.iconUrl(), request.published(), request.pufferpanelId(), request.motdTemplateId())),
                whitelistService.version(), banService.version());
    }

    public record EditServerRequest(
            @Schema(description = "Unique server id, also used as serverId in the mod config", example = "exampleserver")
            @Pattern(regexp = "[a-z0-9_-]{1,64}", message = "lowercase letters, numbers, _ and - only") String id,

            @Schema(description = "Display name shown on the dashboard and in Discord", example = "Example Server")
            @Size(min = 1, max = 100) String name,

            @Schema(description = "Address players connect to", example = "play.example.com:25565")
            @Size(max = 100) String publicAddress,

            @Schema(description = "Modpack name", example = "All The Mods 10") @Size(max = 100) String modpack,

            @Schema(description = "Where players download the modpack") @Size(max = 300) String modpackUrl,

            @Schema(description = "The modpack's own version", example = "0.7.1") @Size(max = 32) String modpackVersion,

            @Schema(description = "Launcher players should install it with", example = "CurseForge")
            @Size(max = 32) String launcher,

            @Schema(description = "The modpack's image") @Size(max = 300) String iconUrl,

            @Schema(description = "Whether players see this server in Discord's /serverinfo") Boolean published,

            @Schema(description = "PufferPanel server this runs as (its 8-character id), checked against the panel; an empty string unlinks, omit to leave it as it is")
            @Pattern(regexp = "[A-Za-z0-9]{0,8}", message = "not a PufferPanel server id") String pufferpanelId,

            @Schema(description = "Network MOTD it shows (an id from /api/admin/motds); 0 goes back to its own, omit to leave it as it is")
            @Min(0) Long motdTemplateId) {}

    @PostMapping("/{id}/reset-token")
    @PreAuthorize("hasAuthority('servers.edit')")
    @Operation(summary = "Reset a server's token",
            description = "Generates a new token and invalidates the old one immediately. The token is shown only once.")
    public ServerService.RegisteredServer resetToken(@PathVariable String id) {
        return serverService.resetToken(id);
    }

    @GetMapping("/{id}/heartbeats")
    @PreAuthorize("hasAuthority('servers.view')")
    @Operation(summary = "Server heartbeat history", description = "Heartbeats from the last `hours` hours (1-168), most recent first.")
    public List<HeartbeatView> heartbeats(@PathVariable String id, @RequestParam(defaultValue = "24") @Min(1) @Max(168) int hours) {
        Instant since = Instant.now().minus(Duration.ofHours(hours));
        return serverService.heartbeatHistory(id, since).stream().map(HeartbeatView::from).toList();
    }

    public record HeartbeatView(
            Instant recordedAt, int playerCount, int maxPlayers, double tps,
            @Schema(description = "Average ms per tick; unlike tps it keeps moving while the server is still keeping up. 0 for heartbeats recorded before the mod reported it")
            double msptAvg,
            int memoryUsedMb, int memoryMaxMb) {
        static HeartbeatView from(ServerHeartbeat h) {
            return new HeartbeatView(h.getRecordedAt(), h.getPlayerCount(), h.getMaxPlayers(), h.getTps(),
                    h.getMsptAvg(), h.getMemoryUsedMb(), h.getMemoryMaxMb());
        }
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('servers.delete')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a server",
            description = "Also deletes its heartbeat history. It stops being able to authenticate immediately. With "
                    + "`pufferpanel=true`, the PufferPanel server it's linked to is deleted too, files and world included; "
                    + "if PufferPanel refuses, nothing is removed (502).")
    public void remove(@PathVariable String id, @RequestParam(defaultValue = "false") boolean pufferpanel) {
        serverService.remove(id, pufferpanel);
    }
}


