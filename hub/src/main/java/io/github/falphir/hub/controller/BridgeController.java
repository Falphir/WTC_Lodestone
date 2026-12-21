package io.github.falphir.hub.controller;

import java.time.Instant;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.github.falphir.hub.entity.GameServer;
import io.github.falphir.hub.entity.NetworkBan;
import io.github.falphir.hub.entity.WhitelistedPlayer;
import io.github.falphir.hub.service.BanService;
import io.github.falphir.hub.service.LinkCodeService;
import io.github.falphir.hub.service.MaintenanceService;
import io.github.falphir.hub.service.MotdService;
import io.github.falphir.hub.service.ServerService;
import io.github.falphir.hub.service.WhitelistService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api/bridge")
@Tag(name = "Bridge", description = "Endpoints called by the WTC Lodestone mod")
@SecurityRequirement(name = "serverToken")
public class BridgeController {

    /** Response header carrying the whitelist version; the mod echoes it back once applied. */
    public static final String WHITELIST_VERSION_HEADER = "X-Whitelist-Version";

    /** Same idea for the ban list. */
    public static final String BAN_VERSION_HEADER = "X-Ban-Version";

    private final ServerService serverService;
    private final WhitelistService whitelistService;
    private final BanService banService;
    private final LinkCodeService linkCodes;
    private final MotdService motds;
    private final MaintenanceService maintenance;
    private final long whitelistSyncIntervalSeconds;

    public BridgeController(ServerService serverService, WhitelistService whitelistService, BanService banService,
            LinkCodeService linkCodes, MotdService motds, MaintenanceService maintenance,
            @Value("${lodestone.whitelist-sync-interval-seconds:10}") long whitelistSyncIntervalSeconds) {
        this.motds = motds;
        this.maintenance = maintenance;
        this.serverService = serverService;
        this.whitelistService = whitelistService;
        this.banService = banService;
        this.linkCodes = linkCodes;
        this.whitelistSyncIntervalSeconds = whitelistSyncIntervalSeconds;
    }

    @PostMapping("/hello")
    @Operation(summary = "Server check-in",
            description = "Called by the mod on startup with its versions and settings. Returns how often to send heartbeats and to poll the whitelist, "
                    + "the network kick message (empty: use the mod config's own), this server's network MOTD (null: keep its own), and its maintenance message (null: not in maintenance).")
    public HelloResponse hello(Authentication authentication, @Valid @RequestBody(required = false) HelloRequest request) {
        HelloRequest r = request != null ? request : new HelloRequest(null, null, null, null, null, null, null, null);
        GameServer server = serverService.checkIn(authentication.getName(), r.modVersion(), r.minecraftVersion(), r.loader(),
                r.loaderVersion(), r.capabilities(), r.syncWhitelist(), r.enforceWhitelist(), r.syncBans());
        return new HelloResponse(server.getId(), server.getName(), "Connected to WTC Lodestone",
                serverService.heartbeatInterval().toSeconds(), whitelistSyncIntervalSeconds, whitelistService.kickMessage(),
                banService.message(), motds.renderFor(server), maintenance.forMod(server.getId()).screen());
    }

    public record HelloRequest(
            @Size(max = 32) String modVersion,
            @Size(max = 32) String minecraftVersion,
            /** "neoforge", "forge"; null from mods older than this field. Any other loader is stored as sent. */
            @Size(max = 32) String loader,
            @Size(max = 32) String loaderVersion,
            /** What this build supports ("whitelist", "bans", "motd", "linkCodes", ...); null from mods older than this field, read as that 1.0 set. Unknown names are kept. */
            @Size(max = 30) List<@Size(max = 32) String> capabilities,
            Boolean syncWhitelist,
            /** The server's own enforce-whitelist setting; null from mods older than this field. */
            Boolean enforceWhitelist,
            /** Whether it applies the network ban list (its syncBans config); null from mods older than this field. */
            Boolean syncBans) {}

    public record HelloResponse(String serverId, String name, String message, long heartbeatIntervalSeconds,
            long whitelistSyncIntervalSeconds, String whitelistMessage,
            /** What a network-banned player is told; {reason} and {expires} are the mod's to fill in. */
            String banMessage,
            /** This server's network MOTD, filled in; null: keep its own. */
            String motd,
            /** While it's in maintenance, what non-ops are refused and kicked with; null when it isn't, or its mod can't refuse them. */
            String maintenance) {}

    @PostMapping("/heartbeat")
    @Operation(summary = "Server heartbeat",
            description = "Called periodically by the mod with the server's current stats. Answers with the network kick message, MOTD and maintenance message, "
                    + "so a change on the dashboard reaches running servers without waiting for their next restart.")
    public HeartbeatResponse heartbeat(Authentication authentication, @Valid @RequestBody HeartbeatRequest request) {
        List<ServerService.OnlinePlayer> players = request.players() == null ? List.of()
                : request.players().stream().map(p -> new ServerService.OnlinePlayer(p.uuid(), p.name())).toList();
        serverService.recordHeartbeat(authentication.getName(), request.playerCount(), request.maxPlayers(),
                request.tps(), request.msptAvg(), request.memoryUsedMb(), request.memoryMaxMb(), players);
        return new HeartbeatResponse(whitelistService.kickMessage(), banService.message(), motds.renderFor(authentication.getName()),
                maintenance.forMod(authentication.getName()).screen());
    }

    /** Older mods discard the body, so adding to it is safe. {@code motd} null: keep the server's own; {@code maintenance} as in hello. */
    public record HeartbeatResponse(String whitelistMessage, String banMessage, String motd, String maintenance) {}

    @GetMapping("/maintenance")
    @Operation(summary = "Maintenance and MOTD",
            description = "Polled by the mod as often as the whitelist, so starting, ending or cancelling maintenance reaches a server "
                    + "within seconds rather than at its next heartbeat. While maintenance is upcoming, says when it starts and what "
                    + "players will be told, so the mod can count them down and turn them away on time by itself.")
    public MaintenanceResponse maintenance(Authentication authentication) {
        return maintenanceFor(authentication.getName());
    }

    @PutMapping("/maintenance")
    @Operation(summary = "Start maintenance from in game",
            description = "The mod's /maintenance start: puts this server, and only this one, into maintenance now or in "
                    + "startsInSeconds. The player who ran it comes in the X-Lodestone-On-Behalf-Of header, for the history. "
                    + "Answers as the poll does, so the countdown starts at once.")
    public MaintenanceResponse startMaintenance(Authentication authentication, @Valid @RequestBody CommandMaintenanceRequest request) {
        long seconds = request.startsInSeconds() == null ? 0 : request.startsInSeconds();
        maintenance.start(authentication.getName(), request.message(), null, Instant.now().plusSeconds(seconds));
        return maintenanceFor(authentication.getName());
    }

    @DeleteMapping("/maintenance")
    @Operation(summary = "End maintenance from in game",
            description = "The mod's /maintenance end: ends this server's own maintenance, or cancels it before it starts. "
                    + "The network's, if on, stays on. Answers as the poll does.")
    public MaintenanceResponse endMaintenance(Authentication authentication) {
        maintenance.end(authentication.getName());
        return maintenanceFor(authentication.getName());
    }

    /** What the poll answers; the server hears of whatever is planned as it reads it. */
    private MaintenanceResponse maintenanceFor(String serverId) {
        maintenance.heard(serverId);
        MaintenanceService.ForMod state = maintenance.forMod(serverId);
        return new MaintenanceResponse(motds.renderFor(serverId), state.screen(), state.upcoming(), state.startsInSeconds());
    }

    /**
     * @param message         as on the dashboard; optional
     * @param startsInSeconds 0 or null: now. At most 48 hours
     */
    public record CommandMaintenanceRequest(@Size(max = 500) String message, @Min(0) @Max(172_800) Long startsInSeconds) {}

    /**
     * @param motd                       as in hello
     * @param maintenance                as in hello
     * @param upcomingMaintenance        while maintenance is coming, what non-ops will be refused and kicked with; else null
     * @param maintenanceStartsInSeconds how long until it starts, from now; null when none is coming
     */
    public record MaintenanceResponse(String motd, String maintenance, String upcomingMaintenance, Long maintenanceStartsInSeconds) {}

    public record HeartbeatRequest(
            @Min(0) int playerCount,
            @Min(0) int maxPlayers,
            @Min(0) double tps,
            /** Average ms per tick. 0 from mods older than this field, which only sent the derived tps. */
            @Min(0) double msptAvg,
            @Min(0) int memoryUsedMb,
            @Min(0) int memoryMaxMb,
            /** Who is on right now. Null from mods older than this field; the hub keeps it in memory only. */
            @Size(max = 1000) List<@Valid OnlinePlayerRequest> players) {}

    public record OnlinePlayerRequest(@NotBlank @Size(max = 36) String uuid, @NotBlank @Size(max = 16) String name) {}

    @GetMapping("/whitelist")
    @Operation(summary = "Network whitelist",
            description = "Polled by the mod, which mirrors it into the server's whitelist.json. "
                    + "The " + WHITELIST_VERSION_HEADER + " header identifies this version of the list. "
                    + "204 (no body) means nobody has ever been added to the hub whitelist yet -- "
                    + "the mod should leave the server's existing whitelist alone rather than wipe it.")
    public ResponseEntity<List<WhitelistEntry>> whitelist() {
        if (!whitelistService.everPopulated()) {
            return ResponseEntity.noContent().build();
        }
        List<WhitelistedPlayer> players = whitelistService.list();
        return ResponseEntity.ok()
                .header(WHITELIST_VERSION_HEADER, whitelistService.version(players))
                .body(players.stream().map(p -> new WhitelistEntry(p.getUuid(), p.getName())).toList());
    }

    /** Same shape as whitelist.json entries. */
    public record WhitelistEntry(String uuid, String name) {}

    @PostMapping("/whitelist/applied")
    @Operation(summary = "Whitelist applied", description = "The mod applied this whitelist version to the server.")
    public void whitelistApplied(Authentication authentication, @Valid @RequestBody WhitelistAppliedRequest request) {
        serverService.whitelistApplied(authentication.getName(), request.version());
    }

    public record WhitelistAppliedRequest(@NotBlank @Size(max = 64) String version) {}

    @GetMapping("/bans")
    @Operation(summary = "Network ban list",
            description = "Polled by the mod, which applies these bans to the server, tagged as its own, and lifts the ones "
                    + "no longer listed. Bans it didn't get from here are never touched, so unlike the whitelist an empty "
                    + "list is safe to apply. The " + BAN_VERSION_HEADER + " header identifies this version of the list.")
    public ResponseEntity<List<BanEntry>> bans() {
        List<NetworkBan> active = banService.active();
        return ResponseEntity.ok()
                .header(BAN_VERSION_HEADER, banService.version(active))
                .body(active.stream().map(b -> new BanEntry(b.getUuid(), b.getName(), b.getReason(), b.getBannedAt(), b.getExpiresAt())).toList());
    }

    /** {@code expiresAt} null is permanent. */
    public record BanEntry(String uuid, String name, String reason, Instant bannedAt, Instant expiresAt) {}

    @PostMapping("/bans/applied")
    @Operation(summary = "Ban list applied", description = "The mod applied this ban list version to the server.")
    public void bansApplied(Authentication authentication, @Valid @RequestBody WhitelistAppliedRequest request) {
        serverService.bansApplied(authentication.getName(), request.version());
    }

    @PostMapping("/link-code")
    @Operation(summary = "Link code issued",
            description = "The mod showed this code to a player it refused for not being whitelisted. The player claims it with "
                    + "the Discord bot's /link within 5 minutes, which links and whitelists the account they joined with.")
    public void linkCode(@Valid @RequestBody LinkCodeRequest request) {
        linkCodes.offer(request.code(), request.uuid(), request.name());
    }

    public record LinkCodeRequest(
            @NotBlank @Pattern(regexp = AdminWhitelistController.LINK_CODE_REGEX) String code,
            @NotBlank @Pattern(regexp = AdminWhitelistController.UUID_REGEX) String uuid,
            @NotBlank @Size(max = 16) String name) {}
}
