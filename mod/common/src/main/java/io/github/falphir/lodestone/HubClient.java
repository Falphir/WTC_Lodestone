package io.github.falphir.lodestone;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;

/** Talks to the WTC Lodestone hub. Never blocks the server thread; failures only log a warning. */
public final class HubClient {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /** Fallback until the hub tells us its interval on check-in: 20 ticks/s * 60s. */
    private static final int DEFAULT_HEARTBEAT_INTERVAL_TICKS = 20 * 60;

    /** Ticks between heartbeats, as set by the hub. Written by the HTTP thread, read by the server thread. */
    private static volatile int heartbeatIntervalTicks = DEFAULT_HEARTBEAT_INTERVAL_TICKS;

    /**
     * Ticks between whitelist polls, as set by the hub; same threading as heartbeatIntervalTicks.
     * Defaults to the heartbeat's minute, which is what a hub too old to send it expects.
     */
    private static volatile int whitelistSyncIntervalTicks = DEFAULT_HEARTBEAT_INTERVAL_TICKS;

    /**
     * The network kick message from the hub; blank (also: an older hub, or not heard from yet) leaves
     * the mod config's own. Written by the HTTP thread, read by the login check.
     */
    private static volatile String hubWhitelistMessage = "";

    /** The network ban message template from the hub; blank until heard from. Same threading as hubWhitelistMessage. */
    private static volatile String hubBanMessage = "";

    /** Only touched on the server thread. */
    private static boolean warnedEmptyWhitelist = false;

    /** Whitelist version last reported to the hub as applied. Only touched on the server thread. */
    private static String reportedWhitelistVersion = null;

    /**
     * What this build can do, sent in hello so the hub and dashboard know which features apply here.
     * A new mod feature adds its entry; the hub keeps names it doesn't know.
     */
    public static final List<String> CAPABILITIES = List.of("whitelist", "bans", "motd", "linkCodes", "maintenance");

    private HubClient() {}

    public static int heartbeatIntervalTicks() {
        return heartbeatIntervalTicks;
    }

    public static int whitelistSyncIntervalTicks() {
        return whitelistSyncIntervalTicks;
    }

    /**
     * Kick message for players who are not whitelisted: the hub's if it set one, else the mod config's,
     * with {@code &} color codes decoded either way. Blank means vanilla's.
     */
    public static String whitelistMessage() {
        String hub = hubWhitelistMessage;
        return LodestoneConfig.colorCodes(hub.isBlank() ? LodestoneConfig.whitelistMessage() : hub);
    }

    /**
     * What a player refused or kicked for a network ban sees, with their reason and expiry filled in and
     * {@code &} color codes decoded. Only for bans this mod applied: a server's own keep vanilla's wording.
     */
    public static String banMessage(String reason, Date expires) {
        String hub = hubBanMessage;
        return LodestoneConfig.colorCodes(BanMessages.render(hub.isBlank() ? BanMessages.DEFAULT : hub, reason, expires));
    }

    /**
     * This server's network MOTD as the hub last sent it, already filled in; null when the hub says it
     * has none (keep its own). Written from the HTTP threads, applied on the server thread.
     */
    private static volatile String hubMotd = null;

    /** What {@link #applyMotd} last put in place, and the server's own MOTD from before. Server thread only. */
    private static String appliedMotd = null;
    private static String ownMotd = null;

    /**
     * Puts the hub's MOTD in place, or the server's own back once the hub has none. Called every tick,
     * so it's only a comparison until something changes; vanilla rebuilds the server-list status every
     * few seconds, which is when players see it. Only in memory: server.properties is left alone.
     */
    public static void applyMotd(MinecraftServer server) {
        String wanted = hubMotd;
        if (Objects.equals(wanted, appliedMotd)) return;
        if (wanted != null) {
            if (appliedMotd == null) ownMotd = server.getMotd();
            server.setMotd(LodestoneConfig.colorCodes(wanted));
        } else {
            server.setMotd(ownMotd);
        }
        appliedMotd = wanted;
    }

    /**
     * While the hub has this server in maintenance, what non-ops are refused and kicked with (already
     * decoded); null when it isn't. Written from the HTTP threads, read by the login check and the tick.
     */
    private static volatile String hubMaintenance = null;

    /** What {@link #applyMaintenance} last acted on. Server thread only. */
    private static String appliedMaintenance = null;

    /** The message a non-op is refused with while this server is in maintenance; null when it isn't. */
    public static String maintenanceMessage() {
        return hubMaintenance;
    }

    /**
     * Kicks every non-op the moment maintenance starts, or its message changes; logins after that are refused
     * by the login check. Called every tick, so it's only a comparison until something changes. Ops are the
     * staff: whoever can run the server can still get on it to do the work.
     */
    public static void applyMaintenance(MinecraftServer server) {
        String message = hubMaintenance;
        if (Objects.equals(message, appliedMaintenance)) return;
        appliedMaintenance = message;
        if (message == null) {
            Lodestone.LOGGER.info("Maintenance over: everyone can join again");
            return;
        }
        int kicked = 0;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (server.getPlayerList().isOp(player.getGameProfile())) continue;
            player.connection.disconnect(Component.literal(message));
            kicked++;
        }
        Lodestone.LOGGER.info("In maintenance: only ops can join ({} kicked)", kicked);
    }

    /** Seconds until planned maintenance starts, rounded up; -1 when none is coming. */
    public static long maintenanceStartsInSeconds() {
        Upcoming next = upcoming;
        return next == null ? -1 : Math.max(0, (next.startsAtMillis() - System.currentTimeMillis() + 999) / 1000);
    }

    /**
     * The mod's /maintenance start (PUT, with {@code body}) and end (DELETE). The hub answers as the maintenance
     * poll does, so the countdown or the kicks follow at once. Completes with null when the hub took it, or with
     * why not, to tell whoever ran the command. {@code by} names them in the hub's history.
     */
    public static CompletableFuture<String> commandMaintenance(String method, JsonObject body, String by) {
        if (!LodestoneConfig.enabled() || !LodestoneConfig.isReady()) {
            return CompletableFuture.completedFuture("This server isn't connected to the WTC Lodestone hub.");
        }
        String url = baseUrl() + "/api/bridge/maintenance";
        if (LodestoneConfig.dryRun()) {
            Lodestone.LOGGER.info("[dry run] Would {} maintenance at {} for {}", method, url, by);
            return CompletableFuture.completedFuture("Dry run: nothing was sent to the hub.");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("X-Lodestone-On-Behalf-Of", by)
                .header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(response -> {
                    int status = response.statusCode();
                    if (status == 200) {
                        readMessages(JsonParser.parseString(response.body()).getAsJsonObject());
                        return (String) null;
                    }
                    if (status == 404 || status == 405) return "The hub is too old for this; use the dashboard.";
                    if (status == 401 || status == 403) return "The hub refused this server's token. Check 'token' in the config.";
                    Lodestone.LOGGER.warn("WTC Lodestone hub refused /maintenance (HTTP {}): {}", status, response.body());
                    return "The hub refused it (HTTP " + status + ").";
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone could not reach the hub for /maintenance: {}", error.getMessage());
                    return "Couldn't reach the hub. Nothing changed.";
                });
    }

    /** Maintenance the hub has scheduled: the screen it will use, and when it starts by this server's clock. */
    private record Upcoming(String screen, long startsAtMillis) {}

    /** Written from the HTTP threads (the maintenance poll), read on the server thread. Null when none is coming. */
    private static volatile Upcoming upcoming = null;

    /** Seconds before the start at which players are warned in chat. */
    private static final int[] WARN_AT = {3600, 1800, 900, 600, 300, 120, 60, 30, 15, 10, 5, 4, 3, 2, 1};

    /** The start being counted down to, and the next warning in WARN_AT. Server thread only. */
    private static long countingTo = 0;
    private static int nextWarning = 0;
    private static boolean saidStarted = false;

    /**
     * Counts players down to scheduled maintenance in chat, and at zero puts it in place itself, so non-ops are
     * kicked on time rather than at the next poll. Tells them if it's cancelled while counting. Called every tick.
     */
    public static void countDownMaintenance(MinecraftServer server) {
        Upcoming next = upcoming;
        long now = System.currentTimeMillis();
        if (next == null) {
            // the countdown went away: cancelled, or started by the hub's word a moment before this clock got there
            if (countingTo != 0 && hubMaintenance == null) announce(server, "§aMaintenance was cancelled. Carry on!");
            else if (countingTo != 0 && !saidStarted) announce(server, "§eThis server is now in maintenance.");
            countingTo = 0;
            return;
        }
        long left = (next.startsAtMillis() - now + 999) / 1000;
        // each poll measures "seconds from now" afresh, so the same start moves by a second or so: only a real
        // change of plan (or the first sighting) restarts the countdown, with the time left said straight away
        if (countingTo == 0 || Math.abs(next.startsAtMillis() - countingTo) > 3000) {
            countingTo = next.startsAtMillis();
            nextWarning = 0;
            saidStarted = false;
            while (nextWarning < WARN_AT.length && WARN_AT[nextWarning] >= left) nextWarning++;
            // rounded up to a whole minute, or 5 seconds under one: by the time it's heard a second or so has gone,
            // and "1 minute" was meant, not "59 seconds"
            long said = left >= 50 ? (left + 59) / 60 * 60 : left >= 10 ? (left + 4) / 5 * 5 : left;
            if (left > 0) announce(server, "§eThis server goes into maintenance in " + span(said) + ".");
            return;
        }
        countingTo = next.startsAtMillis();
        if (left <= 0) {
            if (hubMaintenance == null) hubMaintenance = next.screen();
            if (!saidStarted) announce(server, "§eThis server is now in maintenance.");
            saidStarted = true;
            return;
        }
        if (nextWarning < WARN_AT.length && left <= WARN_AT[nextWarning]) {
            announce(server, "§eThis server goes into maintenance in " + span(WARN_AT[nextWarning]) + ".");
            while (nextWarning < WARN_AT.length && WARN_AT[nextWarning] >= left) nextWarning++;
        }
    }

    private static void announce(MinecraftServer server, String text) {
        server.getPlayerList().broadcastSystemMessage(Component.literal("§6[Maintenance] " + text), false);
    }

    static String span(long seconds) {
        if (seconds >= 3600 && seconds % 3600 == 0) return seconds == 3600 ? "1 hour" : seconds / 3600 + " hours";
        if (seconds >= 60) {
            long minutes = Math.round(seconds / 60.0);
            return minutes == 1 ? "1 minute" : minutes + " minutes";
        }
        return seconds == 1 ? "1 second" : seconds + " seconds";
    }

    /** The kick and ban messages, and the MOTD, ride on both the hello and the heartbeat response. */
    private static void readMessages(JsonObject body) {
        // an older hub sends no "motd" at all, which must leave things as they are; null means "none"
        if (body.has("motd")) {
            JsonElement motd = body.get("motd");
            hubMotd = motd.isJsonNull() ? null : motd.getAsString();
        }
        // only the maintenance poll sends these; null means nothing is scheduled (or it was cancelled)
        if (body.has("upcomingMaintenance")) {
            JsonElement screen = body.get("upcomingMaintenance");
            JsonElement seconds = body.get("maintenanceStartsInSeconds");
            upcoming = screen.isJsonNull() || seconds == null || seconds.isJsonNull() ? null
                    : new Upcoming(LodestoneConfig.colorCodes(screen.getAsString()),
                            System.currentTimeMillis() + seconds.getAsLong() * 1000);
        }
        // an older hub never sends it, and null means maintenance is over. Except just as a countdown ends: this
        // server puts it in place itself, and the hub may answer "not yet" for a second before it agrees
        if (body.has("maintenance")) {
            JsonElement maintenance = body.get("maintenance");
            Upcoming next = upcoming;
            boolean startingNow = next != null && next.startsAtMillis() <= System.currentTimeMillis() + 2000;
            if (!maintenance.isJsonNull()) hubMaintenance = LodestoneConfig.colorCodes(maintenance.getAsString());
            else if (!startingNow) hubMaintenance = null;
        }
        JsonElement message = body.get("whitelistMessage");
        if (message != null && !message.isJsonNull()) {
            hubWhitelistMessage = message.getAsString();
        }
        JsonElement ban = body.get("banMessage");
        if (ban != null && !ban.isJsonNull()) {
            hubBanMessage = ban.getAsString();
        }
    }

    /** A link code this server handed out. A minute short of the hub's 5, so one shown here is never already dead there. */
    private record IssuedCode(String code, long expiresAt) {}

    private static final long LINK_CODE_TTL_MS = Duration.ofMinutes(4).toMillis();

    /** Keyed by player UUID, so reconnecting shows the same code. Read and written from the login check only. */
    private static final Map<UUID, IssuedCode> linkCodes = new ConcurrentHashMap<>();

    /**
     * The code to show a player refused for not being whitelisted, so they can claim the account with the
     * bot's /link. The hub hears about it asynchronously -- a login check must never wait on the network --
     * and the player only types it into Discord well after that. Null when this server doesn't take its
     * whitelist from the hub, since a link would never let them in here.
     */
    public static String linkCode(GameProfile profile) {
        if (!LodestoneConfig.isReady() || !LodestoneConfig.syncWhitelist() || LodestoneConfig.dryRun()) return null;

        long now = System.currentTimeMillis();
        linkCodes.values().removeIf(issued -> issued.expiresAt() < now);
        IssuedCode issued = linkCodes.get(profile.getId());
        if (issued != null) return issued.code();

        String code = LinkCodes.generate();
        linkCodes.put(profile.getId(), new IssuedCode(code, now + LINK_CODE_TTL_MS));

        JsonObject body = new JsonObject();
        body.addProperty("code", code);
        body.addProperty("uuid", profile.getId().toString());
        body.addProperty("name", profile.getName());
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/bridge/link-code"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenAccept(response -> {
                    if (response.statusCode() >= 300) {
                        Lodestone.LOGGER.warn("WTC Lodestone hub refused a link code (HTTP {})", response.statusCode());
                    }
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone could not send a link code: {}", error.getMessage());
                    return null;
                });
        return code;
    }

    /** Checks in with the hub: reports this server's setup, and logs whether the connection and token work. */
    public static void hello(Lodestone.Platform platform, boolean enforceWhitelist) {
        String url = baseUrl() + "/api/bridge/hello";

        if (LodestoneConfig.dryRun()) {
            Lodestone.LOGGER.info("[dry run] Would check in with hub at {}", url);
            return;
        }

        JsonObject body = new JsonObject();
        body.addProperty("modVersion", platform.modVersion());
        body.addProperty("minecraftVersion", platform.minecraftVersion());
        body.addProperty("loader", platform.loader());
        body.addProperty("loaderVersion", platform.loaderVersion());
        body.addProperty("syncWhitelist", LodestoneConfig.syncWhitelist());
        // server.properties, not ours: with this off, syncing the whitelist never kicks anyone,
        // so the hub shows it rather than letting the mismatch pass silently.
        body.addProperty("enforceWhitelist", enforceWhitelist);
        body.addProperty("syncBans", LodestoneConfig.syncBans());
        JsonArray capabilities = new JsonArray();
        CAPABILITIES.forEach(capabilities::add);
        body.add("capabilities", capabilities);

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(HubClient::handleHelloResponse)
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone hub unreachable at {}: {}", url, error.getMessage());
                    return null;
                });
    }

    private static void handleHelloResponse(HttpResponse<String> response) {
        int status = response.statusCode();

        if (status == 200) {
            JsonObject body = JsonParser.parseString(response.body()).getAsJsonObject();
            String hubServerId = body.get("serverId").getAsString();
            Lodestone.LOGGER.info("Connected to WTC Lodestone hub as '{}' ({})",
                    hubServerId, body.get("name").getAsString());

            // older hubs don't send it; keep the default then
            if (body.has("heartbeatIntervalSeconds")) {
                int seconds = body.get("heartbeatIntervalSeconds").getAsInt();
                heartbeatIntervalTicks = Math.max(20 * 10, seconds * 20);
            }
            // a poll is one small GET, but a misconfigured 0 shouldn't make it one per tick
            if (body.has("whitelistSyncIntervalSeconds")) {
                int seconds = body.get("whitelistSyncIntervalSeconds").getAsInt();
                whitelistSyncIntervalTicks = Math.max(20 * 5, seconds * 20);
            }
            readMessages(body);

            if (!hubServerId.equals(LodestoneConfig.serverId())) {
                Lodestone.LOGGER.warn("Config says serverId '{}' but this token belongs to '{}'. Check the config.",
                        LodestoneConfig.serverId(), hubServerId);
            }
        } else if (status == 401 || status == 403) {
            Lodestone.LOGGER.warn("WTC Lodestone hub rejected this server's token (HTTP {}). Check 'token' in the config.", status);
        } else {
            Lodestone.LOGGER.warn("WTC Lodestone hub check-in failed (HTTP {})", status);
        }
    }

    /** Sends the server's current player count, who is on, tick time and memory usage to the hub. Server thread only. */
    public static void heartbeat(MinecraftServer server) {
        String url = baseUrl() + "/api/bridge/heartbeat";

        if (LodestoneConfig.dryRun()) {
            Lodestone.LOGGER.info("[dry run] Would send heartbeat to hub at {}", url);
            return;
        }

        Runtime runtime = Runtime.getRuntime();
        long memoryUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        long memoryMaxMb = runtime.maxMemory() / (1024 * 1024);
        // mspt is the honest number: tps saturates at 20 the moment a tick fits in its 50ms budget,
        // so it can't show a server going from comfortable to nearly-late.
        double mspt = Lodestone.averageTickMillis(server);
        double tps = Math.min(20.0, 1000.0 / Math.max(50.0, mspt));

        JsonArray players = new JsonArray();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("uuid", player.getUUID().toString());
            entry.addProperty("name", player.getGameProfile().getName());
            players.add(entry);
        }

        JsonObject body = new JsonObject();
        body.addProperty("playerCount", server.getPlayerCount());
        body.addProperty("maxPlayers", server.getMaxPlayers());
        body.addProperty("tps", tps);
        body.addProperty("msptAvg", mspt);
        body.addProperty("memoryUsedMb", memoryUsedMb);
        body.addProperty("memoryMaxMb", memoryMaxMb);
        body.add("players", players);

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    // older hubs answer with an empty body; keep whatever hello gave us then
                    if (response.statusCode() == 200 && !response.body().isBlank()) {
                        readMessages(JsonParser.parseString(response.body()).getAsJsonObject());
                    }
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone heartbeat failed: {}", error.getMessage());
                    return null;
                });
    }

    /** Set once the hub answers the maintenance poll with 404: it's older than the poll, so asking again is pointless. */
    private static volatile boolean maintenancePollUnsupported = false;

    public static boolean pollsMaintenance() {
        return !maintenancePollUnsupported;
    }

    /**
     * Asks the hub for this server's maintenance (and MOTD) as often as the whitelist is polled, so starting, ending
     * or cancelling it lands within seconds instead of at the next heartbeat, and a countdown starts on time.
     */
    public static void pollMaintenance() {
        if (LodestoneConfig.dryRun()) return; // the heartbeat already says what a dry run would do; once a minute is enough
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/bridge/maintenance"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .GET()
                .build();
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    if (response.statusCode() == 200) {
                        readMessages(JsonParser.parseString(response.body()).getAsJsonObject());
                    } else if (response.statusCode() == 404) {
                        maintenancePollUnsupported = true;
                        Lodestone.LOGGER.info("This WTC Lodestone hub is older than the maintenance poll; maintenance follows the heartbeat");
                    }
                })
                .exceptionally(error -> null); // the heartbeat reports the hub being unreachable; once a minute is enough
    }

    /** Fetches the network whitelist from the hub and mirrors it into this server's whitelist. */
    public static void syncWhitelist(MinecraftServer server) {
        String url = baseUrl() + "/api/bridge/whitelist";

        if (LodestoneConfig.dryRun()) {
            Lodestone.LOGGER.info("[dry run] Would sync whitelist from hub at {}", url);
            return;
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .GET()
                .build();

        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    // 204: nobody has ever been added to the hub whitelist -- leave this server's alone
                    // rather than wipe it (see WhitelistService.everPopulated() on the hub).
                    if (response.statusCode() == 204) {
                        if (!warnedEmptyWhitelist) {
                            Lodestone.LOGGER.warn("Hub whitelist is empty - leaving this server's whitelist untouched. Import it on the dashboard.");
                            warnedEmptyWhitelist = true;
                        }
                        return;
                    }
                    if (response.statusCode() != 200) {
                        Lodestone.LOGGER.warn("WTC Lodestone whitelist sync failed (HTTP {})", response.statusCode());
                        return;
                    }
                    List<GameProfile> players = parseWhitelist(response.body());
                    String version = response.headers().firstValue("X-Whitelist-Version").orElse(null);
                    server.execute(() -> {
                        applyWhitelist(server, players);
                        reportWhitelistApplied(version);
                    });
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone whitelist sync failed: {}", error.getMessage());
                    return null;
                });
    }

    private static List<GameProfile> parseWhitelist(String body) {
        List<GameProfile> players = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(body).getAsJsonArray()) {
            JsonObject entry = element.getAsJsonObject();
            players.add(new GameProfile(UUID.fromString(entry.get("uuid").getAsString()), entry.get("name").getAsString()));
        }
        return players;
    }

    /**
     * Runs on the server thread. Makes the local whitelist exactly match the hub's (which may be
     * genuinely empty -- the hub only sends 200 here once it's confirmed populated at least once,
     * see syncWhitelist), then kicks anyone no longer on it.
     */
    private static void applyWhitelist(MinecraftServer server, List<GameProfile> players) {
        UserWhiteList whitelist = server.getPlayerList().getWhiteList();
        Set<UUID> wanted = players.stream().map(GameProfile::getId).collect(Collectors.toSet());
        int removed = 0;
        int added = 0;

        for (UserWhiteListEntry entry : List.copyOf(whitelist.getEntries())) {
            // getUser() is protected in vanilla; each loader module widens it with an access
            // transformer. That file is the one thing here a loader has to provide -- Forge takes
            // the same one, but a Fabric module would need an access widener in its place.
            GameProfile user = entry.getUser();
            if (user != null && !wanted.contains(user.getId())) {
                whitelist.remove(user);
                removed++;
            }
        }
        for (GameProfile player : players) {
            if (!whitelist.isWhiteListed(player)) {
                whitelist.add(new UserWhiteListEntry(player));
                added++;
            }
        }

        if (added + removed > 0) {
            Lodestone.LOGGER.info("Whitelist synced from hub: {} added, {} removed", added, removed);
            // Same as vanilla /whitelist remove: only kicks when enforce-whitelist is on
            server.kickUnlistedPlayers(server.createCommandSourceStack());
        }
    }

    /** Tells the hub which whitelist version this server now has. Only sent when it changed. Server thread only. */
    private static void reportWhitelistApplied(String version) {
        if (version == null || version.equals(reportedWhitelistVersion)) return;

        JsonObject body = new JsonObject();
        body.addProperty("version", version);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/bridge/whitelist/applied"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        reportedWhitelistVersion = version;
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenAccept(response -> {
                    if (response.statusCode() >= 300) {
                        Lodestone.LOGGER.warn("WTC Lodestone could not report the applied whitelist (HTTP {})", response.statusCode());
                    }
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone could not report the applied whitelist: {}", error.getMessage());
                    return null;
                });
    }

    /**
     * Tags every ban this mod writes, so it can tell them from the server's own: a ban from /ban here, or
     * one that was in banned-players.json before, has a different source and is never touched.
     */
    public static final String BAN_SOURCE = "WTC Lodestone";

    /** Ban list version last reported to the hub as applied. Only touched on the server thread. */
    private static String reportedBanVersion = null;

    /** One ban from the hub, in the shape vanilla's ban list stores. {@code expires} null is permanent. */
    private record HubBan(GameProfile profile, String reason, Date created, Date expires) {}

    /** Fetches the network ban list from the hub and applies it to this server. */
    public static void syncBans(MinecraftServer server) {
        String url = baseUrl() + "/api/bridge/bans";

        if (LodestoneConfig.dryRun()) {
            Lodestone.LOGGER.info("[dry run] Would sync bans from hub at {}", url);
            return;
        }

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .GET()
                .build();

        HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    if (response.statusCode() != 200) {
                        Lodestone.LOGGER.warn("WTC Lodestone ban sync failed (HTTP {})", response.statusCode());
                        return;
                    }
                    List<HubBan> bans = parseBans(response.body());
                    String version = response.headers().firstValue("X-Ban-Version").orElse(null);
                    server.execute(() -> {
                        applyBans(server, bans);
                        reportBansApplied(version);
                    });
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone ban sync failed: {}", error.getMessage());
                    return null;
                });
    }

    private static List<HubBan> parseBans(String body) {
        List<HubBan> bans = new ArrayList<>();
        for (JsonElement element : JsonParser.parseString(body).getAsJsonArray()) {
            JsonObject entry = element.getAsJsonObject();
            bans.add(new HubBan(
                    new GameProfile(UUID.fromString(entry.get("uuid").getAsString()), entry.get("name").getAsString()),
                    optionalString(entry, "reason"),
                    optionalDate(entry, "bannedAt"),
                    optionalDate(entry, "expiresAt")));
        }
        return bans;
    }

    private static String optionalString(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value == null || value.isJsonNull() ? null : value.getAsString();
    }

    /** banned-players.json keeps dates to the second, so these are cut to the second too, or every comparison would differ. */
    private static Date optionalDate(JsonObject entry, String key) {
        String value = optionalString(entry, key);
        return value == null ? null : Date.from(Instant.parse(value).truncatedTo(ChronoUnit.SECONDS));
    }

    /**
     * Runs on the server thread. Lifts our own bans the hub no longer lists, writes the ones it does
     * (new, or with a changed reason or expiry), and kicks anyone online who just got banned. A ban the
     * server made itself is left alone, even for a player the hub also bans: they're banned either way.
     */
    private static void applyBans(MinecraftServer server, List<HubBan> bans) {
        UserBanList list = server.getPlayerList().getBans();
        Set<UUID> wanted = bans.stream().map(ban -> ban.profile().getId()).collect(Collectors.toSet());
        int lifted = 0;
        int applied = 0;

        for (UserBanListEntry entry : List.copyOf(list.getEntries())) {
            // getUser() is protected in vanilla; the loader's access transformer widens it (see applyWhitelist)
            GameProfile user = entry.getUser();
            if (user != null && BAN_SOURCE.equals(entry.getSource()) && !wanted.contains(user.getId())) {
                list.remove(user);
                lifted++;
            }
        }
        for (HubBan ban : bans) {
            UserBanListEntry existing = list.get(ban.profile());
            if (existing != null && !BAN_SOURCE.equals(existing.getSource())) continue;
            if (existing != null && Objects.equals(existing.getReason(), ban.reason())
                    && Objects.equals(existing.getExpires(), ban.expires())) {
                continue;
            }
            list.add(new UserBanListEntry(ban.profile(), ban.created(), BAN_SOURCE, ban.expires(), ban.reason()));
            applied++;
            // kicked the way vanilla's /ban does, but with the network's message
            ServerPlayer online = server.getPlayerList().getPlayer(ban.profile().getId());
            if (online != null) online.connection.disconnect(Component.literal(banMessage(ban.reason(), ban.expires())));
        }

        if (applied + lifted > 0) {
            Lodestone.LOGGER.info("Bans synced from hub: {} applied, {} lifted", applied, lifted);
        }
    }

    /** Tells the hub which ban list version this server now has. Only sent when it changed. Server thread only. */
    private static void reportBansApplied(String version) {
        if (version == null || version.equals(reportedBanVersion)) return;

        JsonObject body = new JsonObject();
        body.addProperty("version", version);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl() + "/api/bridge/bans/applied"))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + LodestoneConfig.token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        reportedBanVersion = version;
        HTTP.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .thenAccept(response -> {
                    if (response.statusCode() >= 300) {
                        Lodestone.LOGGER.warn("WTC Lodestone could not report the applied ban list (HTTP {})", response.statusCode());
                    }
                })
                .exceptionally(error -> {
                    Lodestone.LOGGER.warn("WTC Lodestone could not report the applied ban list: {}", error.getMessage());
                    return null;
                });
    }

    private static String baseUrl() {
        String url = LodestoneConfig.hubUrl();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}