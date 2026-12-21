package io.github.falphir.hub.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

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

    /** Puts a server, or with {@code serverId} null the whole network, into maintenance; again while on, changes it. */
    @Transactional
    public Maintenance start(String serverId, String message, Instant until) {
        if (until != null && !until.isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The end time has to be in the future");
        }
        Maintenance maintenance = of(serverId);
        maintenance.start(message == null || message.isBlank() ? null : message.strip(), until);
        audit.record(action(serverId), target(serverId), until == null ? "on" : "on until " + until);
        events.publishEvent(HubEvent.servers(serverId));
        return maintenance;
    }

    /** Takes a server, or the network, out of maintenance. Nothing happens, and nothing is recorded, when it wasn't in it. */
    @Transactional
    public void end(String serverId) {
        Maintenance maintenance = of(serverId);
        if (!maintenance.isActive()) return;
        maintenance.end();
        audit.record(action(serverId), target(serverId), "off");
        events.publishEvent(HubEvent.servers(serverId));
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
        String message = messageFor(server);
        Instant end = endsAt(server);
        return "§e§l" + server.getName() + " is under maintenance§r\n\n"
                + (message == null ? "" : "§f" + message + "§r\n\n")
                + (end == null ? "§7We'll be back soon. Check Discord for updates." : "§7Back in " + backIn(end, false) + ".");
    }

    /** As {@link #screenFor}, for the bridge: also null for a mod build that can't refuse logins, which leaves it unchanged. */
    @Transactional(readOnly = true)
    public String forMod(String serverId) {
        return servers.findById(serverId).filter(s -> s.supports(CAPABILITY)).map(this::screenFor).orElse(null);
    }

    /**
     * How long until {@code end}, roughly: "about 45 minutes", or with {@code brief} "~45 min". Rounded to
     * quarter hours and then whole hours on purpose. The mod kicks non-ops again whenever the text it's sent
     * changes, so a figure that moved every minute would mean a kick, and a log line, every heartbeat.
     */
    public static String backIn(Instant end, boolean brief) {
        long minutes = Math.max(0, Duration.between(Instant.now(), end).toMinutes());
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

    private static String action(String serverId) {
        return serverId == null ? "network.maintenance" : "server.maintenance";
    }

    private static String target(String serverId) {
        return serverId == null ? "network" : serverId;
    }
}
