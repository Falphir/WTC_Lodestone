# Servers: heartbeats, status, maintenance and public listings

How a server's health is reported and derived, who's online, maintenance, and the public listing details players see.

## Heartbeats

**The hub owns the timing, not the mod.** `lodestone.heartbeat-interval-seconds` (default 60) is returned from `POST /api/bridge/hello` as `heartbeatIntervalSeconds`, which `HubClient` converts to ticks for `Lodestone.serverTick`. Change the interval on the hub and servers pick it up on their next restart.

**The whitelist poll has its own, faster interval,** delivered the same way: `lodestone.whitelist-sync-interval-seconds` (default 10), sent as `whitelistSyncIntervalSeconds` and floored at 5s by the mod. A poll stores nothing and publishes no `HubEvent`, so unlike a heartbeat it costs no history rows and no dashboard refetches. A mod talking to a hub too old to send it falls back to 60s.

**Each heartbeat** (`POST /api/bridge/heartbeat`: player count, max players, TPS, memory) is appended to `server_heartbeats` as history for the dashboard's `Sparkline`/`LineChart`. `HeartbeatRetentionTask` prunes it nightly (`lodestone.heartbeat-retention-days`, default 7).

## Capabilities

**Hello carries what the mod build can do** as `capabilities` (`HubClient.CAPABILITIES`, e.g. `["whitelist", "bans", "motd", "linkCodes"]`), stored on `servers.capabilities` (V22).
- **Null means the 1.0 set:** a mod from before the field gets `GameServer.V1_CAPABILITIES`, so the admin view's `mod.capabilities` is never null.
- **Unknown names and loaders are kept, never refused:** a newer mod can talk to an older hub.
- **The hub checks before sending what a server can't apply:** no `motd` capability, no MOTD in hello or heartbeat (`MotdService.renderFor`). The dashboard grays the feature out, saying why (`unsupported` in `format.js`).

## Who's online

Each heartbeat also carries **who** is on (`players`, uuid + name) and the raw **`msptAvg`**.

**Presence is the one piece of server state the hub deliberately doesn't persist.** `ServerService.online` is a `ConcurrentHashMap` replaced wholesale on every heartbeat, and `onlinePlayers(server)` returns empty for a server that has gone quiet past `offlineAfter()`.

**So an empty list means "not known", never "nobody is playing":** an older mod, or the first minute after a hub restart. The dashboard's `OnlinePlayers` renders nothing at all rather than an empty state, and the player count stays the figure that says how many.

**Anything keyed by server id moves with the row:** it has to follow a rename (`edit`) and go on removal (`remove`).

## Status

**Derived, never stored** (`ServerService.status`), checked in this order:
1. `DISABLED`;
2. `MAINTENANCE` (its own or the network's maintenance is on; see below);
3. `NEVER` (no `lastSeen`);
4. `OFFLINE` (`lastSeen` older than 3 missed intervals, `offlineAfter()`);
5. `LAGGING` (latest TPS below `LAGGING_BELOW_TPS`);
6. `ONLINE`.

**The dashboard must not hardcode those thresholds.** The public, unauthenticated `GET /api/info` hands it `heartbeatIntervalSeconds`, `offlineAfterSeconds` and `laggingBelowTps`, so charts draw gaps and badges agree with the server. It also lists every status (`statuses`) and the network's maintenance (`maintenance`, null when it's neither on nor coming).

## Maintenance

**A server is in maintenance while its own or the network's is on** (`MaintenanceService`). Each is a `Maintenance`: `since`, and an optional `until` and `message`. A server's lives on its row; the network's is the one `network_maintenance` row (V25).
- **On and upcoming are derived, like the status:** it's on from `since` until `until`, and upcoming while `since` is ahead. Nothing runs at either edge, so an end time passing writes no audit row and fires no `HubEvent`; dashboards catch up on their own refresh.
- **Only the server's ops can join.** The mod refuses everyone else's login (`PlayerListMixin`) and kicks the non-ops online when it starts (`HubClient.applyMaintenance`). There's no staff list on the hub.
- **What they're told** is composed by the hub (`MaintenanceService.screenFor`): "{name} is under maintenance", the message, then roughly when it's back. `backIn` rounds to quarter hours and then hours on purpose: the mod kicks again whenever the text changes.
- **The status reads `MAINTENANCE`, not `OFFLINE`,** so a server down for planned work never looks like a crash. Alerts (#6) and any crash watchdog must treat it as expected.

**Who turns it on:**
- **The dashboard,** with `servers.power`: `PUT`/`DELETE /api/admin/servers/{id}/maintenance`, and `/api/admin/maintenance` for the whole network. The body has `message`, `until` and `startsAt` (null: now). `DELETE` ends it, or cancels it before it starts.
- **In game,** an op of level 3 with `/maintenance` (`MaintenanceCommand`): `start [now|30s|5m|2h] [message]`, `end`, or no argument for where it stands. Only that server's own, through `PUT`/`DELETE /api/bridge/maintenance`. The audit row's `via` names the player.

**How it reaches a server:** only one that reports the `maintenance` capability (`MaintenanceService.forMod`). An older build gets nothing new, and the dashboard says so.
- **`hello` and the heartbeat** carry `maintenance`: the screen, or null.
- **The mod also polls `GET /api/bridge/maintenance`** on the whitelist interval, so a change lands within seconds, not at the next heartbeat. The poll adds `upcomingMaintenance` (the screen to come) and `maintenanceStartsInSeconds`, counted from now so the server's clock needn't agree with the hub's. The in-game command's answer is the same, so its countdown starts at once.
- **The countdown:** the mod warns players in chat at fixed steps (`WARN_AT`, from 1 h down to 1 s), opening with the time that was picked. At zero it puts maintenance in place itself rather than waiting for the hub, and says so. It also says when one is cancelled.
- **It counts from when the server hears,** not from the click: the first poll that sees a planned start moves it, and its end, back by however long that took (`MaintenanceService.heard`). For the network's, the first server to hear sets it for all. That "not heard yet" state is in memory, so after a hub restart a start keeps its planned time.

## Public server listings

Each `GameServer` carries the details players are shown alongside the operational ones: `publicAddress`, `modpack`, `modpackUrl`, `modpackVersion`, `launcher`, `iconUrl` and a `published` flag (`ListingView` in `AdminServerController`).

**Where they're set:** at registration (`POST /api/admin/servers`) or later through `PATCH /api/admin/servers/{id}`. Both go through `ServerService.applyListing`, the one place that maps patch fields onto the row. The dashboard renders both forms from one `ListingFields` component.

**`modpackVersion` is the pack's own version.** It has nothing to do with the `modVersion`/`minecraftVersion`/`loader`/`loaderVersion` the mod self-reports.

**`iconUrl` is the modpack's image:** a thumbnail on the dashboard's server page, and on that server's embed in `/serverinfo`. An embed only gets one thumbnail, so `/serverinfo` sends a header embed plus one card per server. That caps it at 9 servers, since Discord allows 10 embeds per message.

**This used to be a separate `discord_servers` table** with its own ids, so every server was entered twice: once on the dashboard for its token, once through the bot's `/server` to be listed, with nothing keeping the two in step. V12 folded it in.

**`published` is the single switch** that decides whether players see a server, and the bot filters on it (`hub.listPublishedServers`). A server that should be listed must therefore be registered here, token and all, even if it never connects.
