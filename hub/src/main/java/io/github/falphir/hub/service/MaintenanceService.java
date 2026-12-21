package io.github.falphir.hub.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import io.github.falphir.hub.entity.GameServer;
import io.github.falphir.hub.entity.Maintenance;
import io.github.falphir.hub.entity.NetworkMaintenance;
import io.github.falphir.hub.repository.GameServerRepository;
import io.github.falphir.hub.repository.NetworkMaintenanceRepository;

/**
 * Maintenance for one server or the whole network: only ops can join (the mod checks), the status reads
 * MAINTENANCE, and the MOTD can switch. A server is in it when its own or the network's is on.
 * <p>
 * ponytail: an end time passing writes no audit row and fires no HubEvent, since nothing runs then;
 * dashboards catch up on their own refresh. Add a scheduled sweep if that ever matters.
 */
@Service
public class MaintenanceService {

    /** What a mod build that can refuse logins for maintenance reports. */
    public static final String CAPABILITY = "maintenance";

    private static final int NETWORK = 1;
    private static final String NETWORK_KEY = "*"; // never a server id, which is a slug

    /**
     * Planned starts no server has heard of yet, by server id or {@link #NETWORK_KEY}, with when they were planned.
     * ponytail: in memory, so after a hub restart one starts on its planned time, a poll interval short. Store
     * it if that ever matters.
     */
    private final Map<String, Instant> unheard = new ConcurrentHashMap<>();

    private final GameServerRepository servers;
    private final NetworkMaintenanceRepository network;
    private final ApplicationEventPublisher events;
    private final AuditLog audit;

    public MaintenanceService(GameServerRepository servers, NetworkMaintenanceRepository network,
            ApplicationEventPublisher events, AuditLog audit) {
        this.servers = servers;
        this.network = network;
        this.events = events;
        this.audit = audit;
    }

    /** As {@link #start(String, String, Instant, Instant)}, starting now. */
    @Transactional
    public Maintenance start(String serverId, String message, Instant until) {
        return start(serverId, message, until, null);
    }

    /**
     * Puts a server, or with {@code serverId} null the whole network, into maintenance; again while on, changes it.
     * With {@code startsAt} ahead it's upcoming until then, and mods count their players down to it.
     */
    @Transactional
    public Maintenance start(String serverId, String message, Instant until, Instant startsAt) {
        Instant now = Instant.now();
        if (startsAt != null && !startsAt.isAfter(now)) startsAt = null; // a moment ago is now
        Instant begins = startsAt != null ? startsAt : now;
        if (until != null && !until.isAfter(begins)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end time has to be after it starts");
        }
        Maintenance maintenance = of(serverId);
        Instant before = maintenance.getSince();
        maintenance.start(message == null || message.isBlank() ? null : message.strip(), until, startsAt);
        if (!maintenance.isUpcoming()) unheard.remove(key(serverId));
        else if (!maintenance.getSince().equals(before)) unheard.put(key(serverId), now);
        String from = maintenance.isUpcoming() ? " from " + maintenance.getSince() : "";
        audit.record(action(serverId), target(serverId), "on" + from + (until == null ? "" : " until " + until));
        events.publishEvent(HubEvent.servers(serverId));
        return maintenance;
    }

    /**
     * Takes a server, or the network, out of maintenance, or cancels it while it's still upcoming. Nothing happens,
     * and nothing is recorded, when it's neither.
     */
    @Transactional
    public void end(String serverId) {
        unheard.remove(key(serverId));
        Maintenance maintenance = of(serverId);
        if (!maintenance.isActive() && !maintenance.isUpcoming()) return;
        String detail = maintenance.isUpcoming() ? "cancelled" : "off";
        maintenance.end();
        audit.record(action(serverId), target(serverId), detail);
        events.publishEvent(HubEvent.servers(serverId));
    }

    /**
     * A server's maintenance poll just told it what's coming: a planned start it's the first to hear of is moved
     * back by however long that took, so its players get the whole countdown that was picked. For the network's,
     * the first server to hear sets it for all.
     */
    @Transactional
    public void heard(String serverId) {
        for (String key : List.of(serverId, NETWORK_KEY)) {
            Instant plannedAt = unheard.remove(key);
            if (plannedAt == null) continue;
            String id = key.equals(NETWORK_KEY) ? null : serverId;
            Maintenance maintenance = of(id);
            if (!maintenance.isUpcoming()) continue;
            maintenance.delay(Duration.between(plannedAt, Instant.now()));
            events.publishEvent(HubEvent.servers(id));
        }
    }

    /** The network-wide maintenance, on or not. */
    @Transactional(readOnly = true)
    public Maintenance network() {
        return network.findById(NETWORK).map(NetworkMaintenance::getMaintenance).orElseGet(Maintenance::new);
    }

    public boolean isOn(GameServer server) {
        return server.getMaintenance().isActive() || network().isActive();
    }

    /** The admin's message for this server's maintenance: its own, else the network's. Null when there's none, or it isn't in maintenance. */
    public String messageFor(GameServer server) {
        Maintenance own = server.getMaintenance();
        Maintenance all = network();
        if (own.isActive() && own.getMessage() != null) return own.getMessage();
        if (all.isActive() && all.getMessage() != null) return all.getMessage();
        return null;
    }

    /**
     * When this server's maintenance ends by itself: the later end of its own and the network's, since it's
     * in maintenance while either is on. Null when one of them has no end time, or it isn't in maintenance.
     */
    public Instant endsAt(GameServer server) {
        Instant end = null;
        for (Maintenance m : List.of(server.getMaintenance(), network())) {
            if (!m.isActive()) continue;
            if (m.getUntil() == null) return null;
            if (end == null || m.getUntil().isAfter(end)) end = m.getUntil();
        }
        return end;
    }

    /**
     * What a non-op refused or kicked during maintenance sees: which server, the admin's message, and when it's
     * back. Null when it isn't in maintenance.
     */
    public String screenFor(GameServer server) {
        if (!isOn(server)) return null;
        return screen(server.getName(), messageFor(server), endsAt(server));
    }

    /**
     * The maintenance that starts next for a server not in maintenance yet: its own or the network's, whichever
     * starts first. Null when it's already in maintenance, or none is coming.
     */
    public Maintenance upcomingFor(GameServer server) {
        if (isOn(server)) return null;
        Maintenance next = null;
        for (Maintenance m : List.of(server.getMaintenance(), network())) {
            if (m.isUpcoming() && (next == null || m.getSince().isBefore(next.getSince()))) next = m;
        }
        return next;
    }

    private static String screen(String name, String message, Instant end) {
        return "§e§l" + name + " is under maintenance§r\n\n"
                + (message == null ? "" : "§f" + message + "§r\n\n")
                + (end == null ? "§7We'll be back soon. Check Discord for updates." : "§7Back in " + backIn(end, false) + ".");
    }

    /**
     * What the mod is told about maintenance.
     *
     * @param screen           while in maintenance, what non-ops are refused and kicked with; null otherwise
     * @param upcoming         the screen the coming one will use, so the mod can turn players away the moment
     *                         its countdown ends, without waiting to hear from the hub; null when none is coming
     * @param startsInSeconds  how long until it starts, counted from now rather than as a time, so the server's
     *                         clock doesn't have to agree with the hub's; null when none is coming
     */
    public record ForMod(String screen, String upcoming, Long startsInSeconds) {
        static final ForMod NONE = new ForMod(null, null, null);
    }

    /** As {@link ForMod}, for the bridge: nothing for a mod build that can't refuse logins, which leaves it unchanged. */
    @Transactional(readOnly = true)
    public ForMod forMod(String serverId) {
        return servers.findById(serverId).filter(s -> s.supports(CAPABILITY)).map(s -> {
            Maintenance next = upcomingFor(s);
            if (next == null) return new ForMod(screenFor(s), null, null);
            // rounded up: 59.9 seconds away is "in 60 seconds", not 59
            long seconds = Math.max(1, (Duration.between(Instant.now(), next.getSince()).toMillis() + 999) / 1000);
            return new ForMod(null, screen(s.getName(), next.getMessage(), next.getUntil()), seconds);
        }).orElse(ForMod.NONE);
    }

    /**
     * How long until {@code end}, roughly: "about 45 minutes", or with {@code brief} "~45 min". Rounded to
     * quarter hours and then whole hours on purpose. The mod kicks non-ops again whenever the text it's sent
     * changes, so a figure that moved every minute would mean a kick, and a log line, every heartbeat.
     */
    public static String backIn(Instant end, boolean brief) {
        // rounded up: a moment past 31 minutes is still "31", or the text would flip as the clock ticks
        long minutes = Math.max(0, (Duration.between(Instant.now(), end).toSeconds() + 59) / 60);
        if (minutes < 5) return brief ? "a few min" : "a few minutes";
        if (minutes < 60) {
            long quarters = (minutes + 14) / 15 * 15;
            if (quarters == 60) return brief ? "~1 h" : "about an hour";
            return brief ? "~" + quarters + " min" : "about " + quarters + " minutes";
        }
        long hours = Math.round(minutes / 60.0);
        if (hours < 48) return brief ? "~" + hours + " h" : hours == 1 ? "about an hour" : "about " + hours + " hours";
        long days = Math.round(hours / 24.0);
        return brief ? "~" + days + " days" : "about " + days + " days";
    }

    private Maintenance of(String serverId) {
        if (serverId == null) {
            return network.findById(NETWORK).orElseGet(() -> network.save(new NetworkMaintenance(NETWORK))).getMaintenance();
        }
        return servers.findById(serverId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown server '" + serverId + "'"))
                .getMaintenance();
    }

    private static String key(String serverId) {
        return serverId == null ? NETWORK_KEY : serverId;
    }

    private static String action(String serverId) {
        return serverId == null ? "network.maintenance" : "server.maintenance";
    }

    private static String target(String serverId) {
        return serverId == null ? "network" : serverId;
    }
}
